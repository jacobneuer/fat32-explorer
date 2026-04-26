# FAT32 Explorer

An interactive Java tool for exploring FAT32 disk images from the command line. It parses the boot sector, walks directory cluster chains, inspects file metadata, and reads file contents directly from the underlying filesystem image.

## Overview

The explorer opens a FAT32 image in read-only mode and provides a small shell for navigating the filesystem and inspecting on-disk structures. It is designed to expose how FAT32 organizes directories, cluster chains, and metadata rather than to behave like a full operating system shell.

The program reads key filesystem parameters from the boot sector, including:

- bytes per sector
- sectors per cluster
- reserved sector count
- number of FATs
- FAT size
- root directory cluster

From those values it computes:

- the start of the FAT region
- the start of the data region
- the byte offset of each cluster in the image

## Supported Commands

### `info`

Prints important FAT32 boot-sector values in both hexadecimal and decimal form.

### `ls`

Lists the contents of the current directory using short FAT32 names.

### `stat <name>`

Shows metadata for a file or directory:

- size
- attributes
- first cluster number

### `size <file>`

Prints the size of a file in bytes.

### `cd <dir>`

Changes the current directory. Supports:

- `.`
- `..`
- standard child directory names

### `read <file> <offset> <bytes>`

Reads a byte range from a file by following its cluster chain and printing printable characters directly while formatting non-printable bytes in hexadecimal.

### `stop`

Closes the disk image and exits the explorer.

## How It Works

The implementation is centered around a few core ideas:

### Boot Sector Parsing

At startup, the program reads the FAT32 boot sector and extracts the values needed to interpret the rest of the image. These fields determine where the FAT begins, where the data region begins, and how to translate cluster numbers into byte offsets.

### Directory Traversal

Directories are read as chains of 32-byte entries. The explorer:

- skips deleted entries
- skips volume-label entries
- combines the high and low cluster values
- constructs short 8.3-style names
- returns file size, attributes, and first-cluster metadata

### FAT Chain Walking

Both directories and files are traversed by following FAT entries from one cluster to the next until an end-of-chain marker is reached.

### File Reads

To satisfy `read <file> <offset> <bytes>`, the program:

1. locates the starting cluster of the file
2. advances across clusters until the requested offset is reached
3. reads bytes from the correct position in the image
4. continues across cluster boundaries as needed

## Project Structure

```text
fat32-explorer/
├── .gitignore
├── README.md
└── src/
    └── Fat32Explorer.java
```

## Build

Compile the program with:

```bash
javac src/Fat32Explorer.java
```

## Run

Run it against a FAT32 image:

```bash
java -cp src Fat32Explorer path/to/image.img
```

Once started, the explorer presents a prompt based on the current directory and accepts the commands described above.

## Design Notes

- The image is opened read-only.
- The implementation currently focuses on short FAT32 directory entries.
- The tool is intended for inspection and learning, not for modifying images.
- The command interpreter is intentionally minimal.

## Author

Jacob Neuer
