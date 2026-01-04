package shortlink;

import java.io.InputStream;
import java.util.Properties;

public class Config {
    public String baseUrl = "clck.ru";
    public int shortCodeLength = 8;
    public int defaultMaxClicks = 10;
    public long ttlSeconds = 86400;
    public long cleanupIntervalSeconds = 30;
    public String storageFile = "./data/storage.json";

    public static Config load() {
        Config c = new Config();
        try (InputStream is = Config.class.getClassLoader().getResourceAsStream("app.properties")) {
            if (is == null) return c;

            Properties p = new Properties();
            p.load(is);

            c.baseUrl = p.getProperty("app.baseUrl", c.baseUrl);
            c.shortCodeLength = Integer.parseInt(p.getProperty("app.shortCodeLength", String.valueOf(c.shortCodeLength)));
            c.defaultMaxClicks = Integer.parseInt(p.getProperty("app.defaultMaxClicks", String.valueOf(c.defaultMaxClicks)));
            c.ttlSeconds = Long.parseLong(p.getProperty("app.ttlSeconds", String.valueOf(c.ttlSeconds)));
            c.cleanupIntervalSeconds = Long.parseLong(p.getProperty("app.cleanupIntervalSeconds", String.valueOf(c.cleanupIntervalSeconds)));
            c.storageFile = p.getProperty("app.storageFile", c.storageFile);

            return c;
        } catch (Exception e) {
            throw new RuntimeException("Failed to load config", e);
        }
    }
}
