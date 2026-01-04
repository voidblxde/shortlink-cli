package shortlink;

import java.awt.Desktop;
import java.net.URI;

public class DesktopBrowserOpener implements BrowserOpener {
    @Override
    public void open(String url) {
        try {
            if (!Desktop.isDesktopSupported()) {
                throw new IllegalStateException("Desktop не поддерживается в этой среде.");
            }
            Desktop.getDesktop().browse(new URI(url));
        } catch (Exception e) {
            throw new RuntimeException("Не удалось открыть браузер: " + e.getMessage(), e);
        }
    }
}
