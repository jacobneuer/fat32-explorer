import java.io.*;
import java.util.*;

public class Fat32Explorer {

    // Boot‑sector fields
    private static int BYTES_PER_SECTION;           // BPB_BytesPerSec
    private static int SECTORS_PER_ALLOCATION_UNIT;           // BPB_SecPerClus
    private static int RESERVED_SECTOR_COUNT;             // BPB_RsvdSecCnt
    private static int NUM_FATS;                // BPB_NumFATs
    private static int FAT_SIZE;                // BPB_FATSz32 (sectors per FAT)
    private static int ROOT_CLUSTER;               // BPB_RootClus

    private static long FAT_START_BYTE;         // start of first FAT
    private static long DATA_START_BYTE;        // start of data region

    // FAT32 image file
    private static RandomAccessFile img;        // FAT32 image – opened read‑only
    private static int cwdCluster;              // current‑working‑directory cluster (0==root)
    private static final Deque<String> cwdPath = new ArrayDeque<>(); // current path

    // File attributes for FAT32
    private static final int ATTR_READ_ONLY = 0x01;
    private static final int ATTR_HIDDEN    = 0x02;
    private static final int ATTR_SYSTEM    = 0x04;
    private static final int ATTR_VOLUME_ID = 0x08;
    private static final int ATTR_DIR       = 0x10;
    private static final int ATTR_ARCHIVE   = 0x20;

    // Entry representing a file or directory in FAT32 short‑name format
    private static class DirEntry {
        String name;
        int attrs;
        long size;
        int firstCluster;     // high+low bytes combined
    }

    public static void main(String[] args) {
        if (args.length != 1) {
            System.err.println("Usage: java Fat32Explorer <fat32 image>");
            return;
        }
        try {
            img = new RandomAccessFile(args[0], "r");
            readBootSector();
            cwdCluster = ROOT_CLUSTER;
            shellLoop();
        } catch (IOException ioe) {
            System.err.println("Error: " + ioe.getMessage());
        }
    }

    private static void readBootSector() throws IOException {
        BYTES_PER_SECTION = readLittleEndianShort(11);
        SECTORS_PER_ALLOCATION_UNIT = readUnsignedByte(13);
        RESERVED_SECTOR_COUNT   = readLittleEndianShort(14);
        NUM_FATS      = readUnsignedByte(16);
        FAT_SIZE      = readLittleEndianInt (36);
        ROOT_CLUSTER     = readLittleEndianInt (44);

        FAT_START_BYTE  = (long) RESERVED_SECTOR_COUNT * BYTES_PER_SECTION;
        DATA_START_BYTE = ((long) RESERVED_SECTOR_COUNT + (long) NUM_FATS * FAT_SIZE) * BYTES_PER_SECTION;
    }

    private static void shellLoop() throws IOException {
        Scanner scanner = new Scanner(System.in);
        while (true) {
            System.out.print(renderPrompt());
            if (!scanner.hasNextLine()) break; // EOF on stdin
            String line = scanner.nextLine().trim();
            if (line.isEmpty()) continue;
            String[] tokens = line.split("\\s+");
            String cmd = tokens[0].toLowerCase();
            try {
                switch (cmd) {
                    case "stop" -> { img.close(); return; }
                    case "info" -> cmdInfo();
                    case "ls"   -> cmdLs();
                    case "stat" -> cmdStat(tokens);
                    case "size" -> cmdSize(tokens);
                    case "cd"   -> cmdCd(tokens);
                    case "read" -> cmdRead(tokens);
                    default      -> System.out.println("Unrecognized command: " + tokens[0]);
                }
            } catch (IllegalArgumentException iae) {
                System.out.println(iae.getMessage());
            }
        }
    }

    private static String renderPrompt() {
        if (cwdPath.isEmpty()) return "/] ";
        StringBuilder sb = new StringBuilder();
        cwdPath.forEach(p -> sb.append('/').append(p));
        sb.append("] ");
        return sb.toString();
    }

    private static void cmdInfo() {
        System.out.printf("BPB_BytesPerSec is 0x%x, %d%n", BYTES_PER_SECTION, BYTES_PER_SECTION);
        System.out.printf("BPB_SecPerClus is 0x%x, %d%n", SECTORS_PER_ALLOCATION_UNIT, SECTORS_PER_ALLOCATION_UNIT);
        System.out.printf("BPB_RsvdSecCnt is 0x%x, %d%n", RESERVED_SECTOR_COUNT, RESERVED_SECTOR_COUNT);
        System.out.printf("BPB_NumFATs is 0x%x, %d%n", NUM_FATS, NUM_FATS);
        System.out.printf("BPB_FATSz32 is 0x%x, %d%n", FAT_SIZE, FAT_SIZE);
    }

    private static void cmdLs() throws IOException {
        List<DirEntry> entries = readDirectory(cwdCluster);

        List<String> names = new ArrayList<>();
        for (DirEntry e : entries) {
            names.add(e.name);
        }

        // add current and parent directory entries if not already present
        if (!names.contains("..")) {
            names.add("..");
        }
        if (!names.contains(".")) {
            names.add(".");
        }

        Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
        System.out.println(String.join(" ", names));
    }

    private static void cmdStat(String[] t) throws IOException {
        if (t.length != 2) throw new IllegalArgumentException("Usage: stat <name>");
        DirEntry e = lookup(t[1]);
        if (e == null) throw new IllegalArgumentException("Error: file/directory does not exist");
        System.out.printf("Size is %d%n", e.size);
        System.out.printf("Attributes %s%n", attrsToString(e.attrs));
        System.out.printf("Next cluster number is 0x%08x%n", e.firstCluster);
    }

    private static void cmdSize(String[] t) throws IOException {
        if (t.length != 2) throw new IllegalArgumentException("Usage: size <file>");
        DirEntry e = lookup(t[1]);
        if (e == null || (e.attrs & ATTR_DIR) != 0) {
            throw new IllegalArgumentException("Error: " + t[1] + " is not a file");
        }
        System.out.printf("Size of %s is %d bytes%n", e.name, e.size);
    }

    private static void cmdCd(String[] t) throws IOException {
        if (t.length != 2) throw new IllegalArgumentException("Usage: cd <dir>");
        String arg = t[1];
        switch (arg) {
            case "." -> { /* no‑op */ }
            case ".." -> {
                if (!cwdPath.isEmpty()) cwdPath.removeLast();
                cwdCluster = (cwdPath.isEmpty() ? ROOT_CLUSTER : lookup("..", cwdCluster).firstCluster);
            }
            default -> {
                DirEntry e = lookup(arg);
                if (e == null || (e.attrs & ATTR_DIR) == 0)
                    throw new IllegalArgumentException("Error: " + arg + " is not a directory");
                // Add the directory to the path and update the current working directory
                cwdPath.addLast(e.name);
                cwdCluster = e.firstCluster;
            }
        }
    }

    private static void cmdRead(String[] t) throws IOException {
        // Parsing command line arguments
        if (t.length != 4) throw new IllegalArgumentException("Usage: read <file> <offset> <bytes>");
        String fname = t[1];
        long offset, nbytes;
        try {
            offset = Long.parseLong(t[2]);
            nbytes = Long.parseLong(t[3]);
        } catch (NumberFormatException nfe) {
            throw new IllegalArgumentException("Error: OFFSET and NUM_BYTES must be numeric");
        }
        if (offset < 0) throw new IllegalArgumentException("Error: OFFSET must be a positive value");
        if (nbytes <= 0) throw new IllegalArgumentException("Error: NUM_BYTES must be greater than zero");

        // Find the file
        DirEntry e = lookup(fname);
        if (e == null || (e.attrs & ATTR_DIR) != 0)
            throw new IllegalArgumentException("Error: " + fname + " is not a file");
        if (offset + nbytes > e.size)
            throw new IllegalArgumentException("Error: attempt to read data outside of file bounds");

        // Read the file data
        byte[] data = readFileBytes(e, offset, (int) nbytes);
        for (byte b : data) {
            // Convert the byte to an unsigned int
            int ub = b & 0xFF;
            // Print the byte as a character if it is printable
            if (ub == 0x10 || (ub >= 0x20 && ub <= 0x7E)) {
                System.out.print((char) ub);
            } else {
                System.out.printf(" 0x%02X ", ub);
            }
        }
        System.out.println();
    }

    private static DirEntry lookup(String name) throws IOException { return lookup(name, cwdCluster); }

    private static DirEntry lookup(String name, int dirClus) throws IOException {
        // Normalize name to upper case
        name = name.toUpperCase();
        for (DirEntry e : readDirectory(dirClus)) {
            if (e.name.equalsIgnoreCase(name)) return e;
        }
        return null;
    }

    private static List<DirEntry> readDirectory(int dirCluster) throws IOException {
        List<DirEntry> list = new ArrayList<>();
        // Walking through the directory chain
        for (int cluster = dirCluster; !isEndOfCluster(cluster); cluster = readFAT(cluster)) {
            // Get the byte offset of the current cluster
            long off = clusterToByteOffset(cluster);
            // Looping through the entries in the current cluster
            for (int i = 0; i < SECTORS_PER_ALLOCATION_UNIT * BYTES_PER_SECTION; i += 32) {
                // Read the first byte of the entry
                img.seek(off + i);
                int firstByte = img.readUnsignedByte();
                if (firstByte == 0x00) return list;   // No more entries
                if (firstByte == 0xE5) continue;      // Deleted
                img.readUnsignedByte();
                img.readUnsignedByte();

                // Finding the attribute byte
                img.seek(off + i + 11);
                int attribute = img.readUnsignedByte();
                // Skip volume/id entries
                if ((attribute & ATTR_VOLUME_ID) != 0) continue;

                // Read the name and extension
                String base = readString(off + i, 8).trim();
                String extension  = readString(off + i + 8, 3).trim();
                String filename = extension.isEmpty() ? base : (base + "." + extension);

                int high = readLittleEndianShort(off + i + 20);
                int low  = readLittleEndianShort(off + i + 26);
                int firstCluster = (high << 16) | low;
                long fileSize = readLittleEndianInt(off + i + 28) & 0xFFFFFFFFL;

                DirEntry e = new DirEntry();
                e.name = filename;
                e.attrs = attribute;
                e.firstCluster = firstCluster;
                e.size = fileSize;
                list.add(e);
            }
        }
        return list;
    }

    private static boolean isEndOfCluster(int v) { return (v & 0x0FFFFFF8) == 0x0FFFFFF8; }

    private static int readFAT(int cluster) throws IOException {
        // Each FAT32 entry is 4 bytes, so the entry for cluster n starts n×4 bytes after the table’s start
        long entryOff = FAT_START_BYTE + (long) cluster * 4;
        img.seek(entryOff);
        int value = readLittleEndianInt();
        // 0xFFFFFFF8 and higher are reserved for special purposes, so we mask them out, leaving only the lower 28 bits
        return value & 0x0FFFFFFF;
    }

    private static long clusterToByteOffset(int cluster) {
        // cluster 0 and 1 are reserved for FAT32, so we start at 2
        long firstSector = (long) (cluster - 2) * SECTORS_PER_ALLOCATION_UNIT + ((DATA_START_BYTE) / BYTES_PER_SECTION);
        return firstSector * BYTES_PER_SECTION;
    }

    private static byte[] readFileBytes(DirEntry e, long fileOffset, int len) throws IOException {
        ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream();
        long remaining = len;
        long offset = fileOffset;
        int cluster = e.firstCluster;
        long clusterSize = (long) BYTES_PER_SECTION * SECTORS_PER_ALLOCATION_UNIT;
        // Move along the cluster chain until we reach starting offset
        while (offset >= clusterSize && !isEndOfCluster(cluster)) {
            // Move to next cluster
            offset = offset - clusterSize;
            // Read next cluster from FAT
            cluster = readFAT(cluster);
        }
        while (remaining > 0 && !isEndOfCluster(cluster)) {
            long position = clusterToByteOffset(cluster) + offset;
            // Read from current cluster
            long toRead = Math.min(clusterSize - offset, remaining);
            img.seek(position);
            byte[] buf = new byte[(int) toRead];
            // Read the data
            img.readFully(buf);
            // Write to output stream
            byteArrayOutputStream.write(buf);
            // Update remaining bytes
            remaining = remaining - toRead;
            offset = 0; // only offset first time
            cluster = readFAT(cluster);
        }
        return byteArrayOutputStream.toByteArray();
    }

    private static String readString(long off, int len) throws IOException {
        byte[] buf = new byte[len];
        img.seek(off);
        img.readFully(buf);
        // Remove null bytes and replace 0xFF with spaces
        return new String(buf).replace((char)0xFF, ' ').replace('\u0000', ' ').trim();
    }

    private static int readUnsignedByte(int off) throws IOException {
        img.seek(off);
        return img.readUnsignedByte();
    }

    private static int readLittleEndianShort(long offset) throws IOException {
        img.seek(offset);
        int lo = img.readUnsignedByte();
        int hi = img.readUnsignedByte();
        return (hi << 8) | lo;
    }

    private static int readLittleEndianInt(long offset) throws IOException {
        img.seek(offset);
        int b0 = img.readUnsignedByte();
        int b1 = img.readUnsignedByte();
        int b2 = img.readUnsignedByte();
        int b3 = img.readUnsignedByte();
        return (b3 << 24) | (b2 << 16) | (b1 << 8) | b0;
    }

    private static int readLittleEndianInt() throws IOException {
        int b0 = img.readUnsignedByte();
        int b1 = img.readUnsignedByte();
        int b2 = img.readUnsignedByte();
        int b3 = img.readUnsignedByte();
        return (b3 << 24) | (b2 << 16) | (b1 << 8) | b0;
    }

    private static String attrsToString(int attr) {
        if (attr == 0) return "NONE";
        List<String> list = new ArrayList<>();
        if ((attr & ATTR_ARCHIVE) != 0) list.add("ATTR_ARCHIVE");
        if ((attr & ATTR_DIR)      != 0) list.add("ATTR_DIRECTORY");
        if ((attr & ATTR_SYSTEM)   != 0) list.add("ATTR_SYSTEM");
        if ((attr & ATTR_HIDDEN)   != 0) list.add("ATTR_HIDDEN");
        if ((attr & ATTR_READ_ONLY)!= 0) list.add("ATTR_READ_ONLY");
        // descending order of bit value already satisfied by if sequence above
        return String.join(" ", list);
    }
}
