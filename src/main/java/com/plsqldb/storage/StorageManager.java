package com.plsqldb.storage;

import com.plsqldb.common.DatabaseException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

public final class StorageManager {
    private static final byte[] MAGIC = new byte[] {'P', 'L', 'S', 'Q', 'L', 'D', 'B', '1'};
    private static final int FORMAT_VERSION = 1;

    private final Path dataDir;
    private final Path dbFile;

    public StorageManager(Path dataDir) {
        if (dataDir == null) {
            throw DatabaseException.internal("Data directory cannot be null");
        }
        this.dataDir = dataDir;
        this.dbFile = dataDir.resolve("catalog.db");
    }

    public Path dataDir() {
        return dataDir;
    }

    public Path dbFile() {
        return dbFile;
    }

    public void initialize() {
        try {
            Files.createDirectories(dataDir);
        } catch (IOException e) {
            throw DatabaseException.internal("Failed to create data directory: " + dataDir, e);
        }
    }

    public Catalog loadCatalog() {
        initialize();
        if (!Files.exists(dbFile)) {
            return new Catalog();
        }
        try {
            byte[] fileBytes = Files.readAllBytes(dbFile);
            ByteBuffer buffer = ByteBuffer.wrap(fileBytes);
            if (buffer.remaining() < MAGIC.length + Integer.BYTES) {
                throw DatabaseException.internal("Corrupted database file: " + dbFile);
            }
            byte[] magic = new byte[MAGIC.length];
            buffer.get(magic);
            for (int i = 0; i < MAGIC.length; i++) {
                if (magic[i] != MAGIC[i]) {
                    throw DatabaseException.internal("Invalid database file format: " + dbFile);
                }
            }
            int version = buffer.getInt();
            if (version != FORMAT_VERSION) {
                throw DatabaseException.internal("Unsupported database file version: " + version);
            }
            byte[] payload = new byte[buffer.remaining()];
            buffer.get(payload);
            try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(payload))) {
                Object obj = ois.readObject();
                if (!(obj instanceof Catalog catalog)) {
                    throw DatabaseException.internal("Database file does not contain a catalog: " + dbFile);
                }
                return catalog;
            }
        } catch (DatabaseException e) {
            throw e;
        } catch (Exception e) {
            throw DatabaseException.internal("Failed to load database file: " + dbFile, e);
        }
    }

    public void saveCatalog(Catalog catalog) {
        if (catalog == null) {
            throw DatabaseException.internal("Catalog cannot be null");
        }
        initialize();
        byte[] payload;
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             ObjectOutputStream oos = new ObjectOutputStream(baos)) {
            oos.writeObject(catalog);
            oos.flush();
            payload = baos.toByteArray();
        } catch (IOException e) {
            throw DatabaseException.internal("Failed to serialize catalog", e);
        }

        ByteBuffer buffer = ByteBuffer.allocate(MAGIC.length + Integer.BYTES + payload.length);
        buffer.put(MAGIC);
        buffer.putInt(FORMAT_VERSION);
        buffer.put(payload);
        buffer.flip();

        Path tmp = dbFile.resolveSibling(dbFile.getFileName().toString() + ".tmp");
        try (FileChannel channel = FileChannel.open(tmp,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE)) {
            while (buffer.hasRemaining()) {
                channel.write(buffer);
            }
            channel.force(true);
        } catch (IOException e) {
            throw DatabaseException.internal("Failed to write database file: " + tmp, e);
        }

        try {
            Files.move(tmp, dbFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicMoveFailed) {
            try {
                Files.move(tmp, dbFile, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                throw DatabaseException.internal("Failed to replace database file: " + dbFile, e);
            }
        }
    }
}
