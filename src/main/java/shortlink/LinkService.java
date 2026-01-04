package shortlink;

import shortlink.Models.*;

import java.net.URI;
import java.net.URISyntaxException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

public class LinkService {
    private static final char[] BASE62 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz".toCharArray();
    private final SecureRandom rnd = new SecureRandom();

    private final Config cfg;
    private final Clock clock;
    private final BrowserOpener browser;

    public LinkService(Config cfg) {
        this(cfg, Clock.systemUTC(), new DesktopBrowserOpener());
    }

    public LinkService(Config cfg, Clock clock, BrowserOpener browser) {
        this.cfg = cfg;
        this.clock = clock;
        this.browser = browser;
    }

    private Instant now() {
        return Instant.now(clock);
    }

    // -------- user --------
    public UUID ensureUser(StorageState s) {
        if (s.activeUserUuid == null) {
            s.activeUserUuid = UUID.randomUUID();
        }
        return s.activeUserUuid;
    }

    public void useUser(StorageState s, UUID uuid) {
        s.activeUserUuid = uuid;
    }

    // -------- cleanup --------
    /**
     * Помечает протухшие ссылки как EXPIRED и создаёт уведомления владельцам (1 раз).
     */
    public int cleanupExpired(StorageState s) {
        Instant now = now();
        int changed = 0;

        for (Link l : s.links) {
            if (l.status == LinkStatus.ACTIVE && l.isExpired(now)) {
                l.status = LinkStatus.EXPIRED;
                changed++;

                addNotification(
                        s,
                        l.ownerUuid,
                        NotificationType.TTL_EXPIRED,
                        l.shortCode,
                        "Срок действия истёк для " + l.shortCode + ". Создайте новую ссылку."
                );
            }
        }

        return changed;
    }

    // -------- core ops --------
    public Link shorten(StorageState s, UUID owner, String url, Integer limitOpt) {
        cleanupExpired(s);

        validateUrl(url);

        int limit = (limitOpt != null) ? limitOpt : cfg.defaultMaxClicks;
        if (limit <= 0) {
            throw new IllegalArgumentException("Лимит переходов должен быть > 0.");
        }

        String code = generateUniqueCode(s);

        Instant now = now();

        Link l = new Link();
        l.id = UUID.randomUUID();
        l.ownerUuid = owner;
        l.originalUrl = url;
        l.shortCode = code;
        l.createdAt = now;
        l.expiresAt = now.plusSeconds(cfg.ttlSeconds);
        l.maxClicks = limit;
        l.clicks = 0;
        l.status = LinkStatus.ACTIVE;

        s.links.add(l);
        return l;
    }

    public List<Link> list(StorageState s, UUID owner) {
        cleanupExpired(s);
        return s.links.stream()
                .filter(l -> l.ownerUuid.equals(owner))
                .sorted(Comparator.comparing(l -> l.createdAt))
                .collect(Collectors.toList());
    }

    public void open(StorageState s, String shortCode) {
        cleanupExpired(s);

        Link l = findByCodeOrThrow(s, shortCode);

        if (l.status == LinkStatus.EXPIRED) {
            throw new IllegalStateException("Срок действия ссылки истёк, ссылка недоступна.");
        }
        if (l.status == LinkStatus.LIMIT_REACHED) {
            throw new IllegalStateException("Лимит переходов исчерпан, ссылка заблокирована.");
        }
        if (l.status != LinkStatus.ACTIVE) {
            throw new IllegalStateException("Ссылка недоступна: " + l.status);
        }

        // до клика — на всякий случай (если clicks/maxClicks уже конфликтуют)
        if (l.isLimitReached()) {
            blockByLimit(s, l);
            throw new IllegalStateException("Лимит переходов исчерпан, ссылка заблокирована.");
        }

        // засчитываем клик
        l.clicks += 1;

        // если после клика лимит достигнут — блокируем и уведомляем
        if (l.isLimitReached()) {
            blockByLimit(s, l);
        }

        browser.open(l.originalUrl);
    }

    public void editLimit(StorageState s, UUID owner, String shortCode, int newLimit) {
        cleanupExpired(s);

        if (newLimit <= 0) {
            throw new IllegalArgumentException("Лимит должен быть > 0.");
        }

        Link l = findByCodeOrThrow(s, shortCode);
        ensureOwner(owner, l);

        if (l.status == LinkStatus.EXPIRED) {
            throw new IllegalStateException("Нельзя редактировать: срок действия ссылки истёк.");
        }
        if (l.status == LinkStatus.LIMIT_REACHED) {
            throw new IllegalStateException("Нельзя редактировать: лимит уже исчерпан, ссылка заблокирована.");
        }

        l.maxClicks = newLimit;

        // если новый лимит уже меньше/равен текущих кликов — блокируем
        if (l.isLimitReached()) {
            blockByLimit(s, l);
        }
    }

    public void delete(StorageState s, UUID owner, String shortCode) {
        cleanupExpired(s);

        Link l = findByCodeOrThrow(s, shortCode);
        ensureOwner(owner, l);

        s.links.removeIf(x -> x.id.equals(l.id));
    }

    public List<Notification> unreadNotifications(StorageState s, UUID owner) {
        cleanupExpired(s);

        return s.notifications.stream()
                .filter(n -> n.ownerUuid.equals(owner) && !n.delivered)
                .sorted(Comparator.comparing(n -> n.createdAt))
                .collect(Collectors.toList());
    }

    public void markDelivered(StorageState s, UUID notificationId) {
        for (Notification n : s.notifications) {
            if (n.id.equals(notificationId)) {
                n.delivered = true;
                return;
            }
        }
    }

    // -------- helpers --------
    private void addNotification(StorageState s, UUID owner, NotificationType type, String shortCode, String msg) {
        Notification n = new Notification();
        n.id = UUID.randomUUID();
        n.ownerUuid = owner;
        n.type = type;
        n.shortCode = shortCode;
        n.message = msg;
        n.createdAt = now();
        n.delivered = false;
        s.notifications.add(n);
    }

    private void blockByLimit(StorageState s, Link l) {
        // чтобы не создавать одинаковые уведомления многократно
        if (l.status == LinkStatus.LIMIT_REACHED) {
            return;
        }

        l.status = LinkStatus.LIMIT_REACHED;

        addNotification(
                s,
                l.ownerUuid,
                NotificationType.LIMIT_REACHED,
                l.shortCode,
                "Лимит переходов исчерпан для " + l.shortCode + ". Создайте новую ссылку."
        );
    }

    private Link findByCodeOrThrow(StorageState s, String code) {
        return s.links.stream()
                .filter(l -> Objects.equals(l.shortCode, code))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Ссылка не найдена: " + code));
    }

    private void ensureOwner(UUID owner, Link link) {
        if (!link.ownerUuid.equals(owner)) {
            throw new SecurityException("Нет прав: это не ваша ссылка.");
        }
    }

    private void validateUrl(String url) {
        try {
            URI u = new URI(url);
            String scheme = u.getScheme();
            if (scheme == null) {
                throw new IllegalArgumentException("Некорректный URL: нет схемы (http/https).");
            }
            if (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https")) {
                throw new IllegalArgumentException("Некорректный URL: нужна схема http/https.");
            }
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Некорректный URL: " + e.getMessage());
        }
    }

    private String generateUniqueCode(StorageState s) {
        Set<String> used = s.links.stream().map(l -> l.shortCode).collect(Collectors.toSet());
        String code;
        do {
            code = randomBase62(cfg.shortCodeLength);
        } while (used.contains(code));
        return code;
    }

    private String randomBase62(int len) {
        char[] buf = new char[len];
        for (int i = 0; i < len; i++) {
            buf[i] = BASE62[rnd.nextInt(BASE62.length)];
        }
        return new String(buf);
    }
}
