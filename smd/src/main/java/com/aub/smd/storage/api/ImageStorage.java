package com.aub.smd.storage.api;

/**
 * Saves uploaded images to disk. The only code in SMD that writes files (CLAUDE.md §4 rule 3).
 * <p>
 * Stored paths are <b>relative to the storage root</b>, e.g. {@code 2026/12/06/<uuid>.png},
 * so the root can move without touching the database.
 */
public interface ImageStorage {

    /**
     * Writes the bytes to {@code <root>/yyyy/MM/dd/<uuid>.<ext>}.
     * The client's file name is never used in the path.
     *
     * @return the stored path, relative to the storage root, with {@code /} separators
     * @throws StorageException if the file cannot be written
     */
    String save(byte[] bytes, ImageFormat format);

    /**
     * Reads a file saved by {@link #save}.
     *
     * @throws StoredFileNotFoundException if the file does not exist
     * @throws StorageException            if the path is invalid (e.g. escapes the root) or cannot be read
     */
    byte[] read(String storedPath);
}
