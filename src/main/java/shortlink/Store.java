package shortlink;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public class Store {
    private final Path file;
    private final ObjectMapper om;

    public Store(String storageFile) {
        this.file = Path.of(storageFile);
        this.om = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    }

    public synchronized StorageState load() {
        try {
            if (!Files.exists(file)) {
                ensureDir();
                StorageState s = new StorageState();
                save(s);
                return s;
            }
            String json = Files.readString(file);
            if (json == null || json.isBlank()) {
                StorageState s = new StorageState();
                save(s);
                return s;
            }
            return om.readValue(json, StorageState.class);
        } catch (Exception e) {
            throw new RuntimeException("Failed to load storage: " + file.toAbsolutePath(), e);
        }
    }

    public synchronized void save(StorageState state) {
        try {
            ensureDir();
            String json = om.writerWithDefaultPrettyPrinter().writeValueAsString(state);
            Files.writeString(file, json);
        } catch (IOException e) {
            throw new RuntimeException("Failed to save storage: " + file.toAbsolutePath(), e);
        }
    }

    private void ensureDir() throws IOException {
        Path dir = file.toAbsolutePath().getParent();
        if (dir != null && !Files.exists(dir)) {
            Files.createDirectories(dir);
        }
    }
}
