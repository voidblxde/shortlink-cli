package shortlink;

import org.junit.jupiter.api.Test;
import shortlink.Models.Link;
import shortlink.Models.LinkStatus;
import shortlink.Models.NotificationType;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

public class LinkServiceTest {

    private static class FakeBrowser implements BrowserOpener {
        final AtomicInteger calls = new AtomicInteger();
        String lastUrl;

        @Override
        public void open(String url) {
            calls.incrementAndGet();
            lastUrl = url;
        }
    }

    private LinkService svc(Config cfg, Instant now, FakeBrowser browser) {
        Clock fixed = Clock.fixed(now, ZoneOffset.UTC);
        return new LinkService(cfg, fixed, browser);
    }

    private Config cfg(int ttlSeconds, int codeLen, int defaultLimit) {
        Config c = new Config();
        c.ttlSeconds = ttlSeconds;
        c.shortCodeLength = codeLen;
        c.defaultMaxClicks = defaultLimit;
        return c;
    }

    @Test
    void ensureUser_generates_uuid_once() {
        var s = new StorageState();
        var service = svc(cfg(60, 8, 10), Instant.parse("2026-01-04T00:00:00Z"), new FakeBrowser());

        UUID u1 = service.ensureUser(s);
        UUID u2 = service.ensureUser(s);

        assertNotNull(u1);
        assertEquals(u1, u2);
    }

    @Test
    void useUser_sets_active_uuid() {
        var s = new StorageState();
        var service = svc(cfg(60, 8, 10), Instant.parse("2026-01-04T00:00:00Z"), new FakeBrowser());

        UUID u = UUID.randomUUID();
        service.useUser(s, u);

        assertEquals(u, s.activeUserUuid);
    }

    @Test
    void shorten_creates_link_with_owner_and_ttl() {
        var s = new StorageState();
        var browser = new FakeBrowser();
        var now = Instant.parse("2026-01-04T00:00:00Z");
        var service = svc(cfg(60, 8, 10), now, browser);

        UUID owner = UUID.randomUUID();
        Link l = service.shorten(s, owner, "https://example.com", 3);

        assertEquals(owner, l.ownerUuid);
        assertEquals("https://example.com", l.originalUrl);
        assertEquals(0, l.clicks);
        assertEquals(3, l.maxClicks);
        assertEquals(LinkStatus.ACTIVE, l.status);
        assertEquals(now, l.createdAt);
        assertEquals(now.plusSeconds(60), l.expiresAt);
        assertEquals(8, l.shortCode.length());
    }

    @Test
    void shorten_default_limit_when_not_provided() {
        var s = new StorageState();
        var service = svc(cfg(60, 8, 7), Instant.parse("2026-01-04T00:00:00Z"), new FakeBrowser());

        Link l = service.shorten(s, UUID.randomUUID(), "https://example.com", null);
        assertEquals(7, l.maxClicks);
    }

    @Test
    void shorten_rejects_non_http_url() {
        var s = new StorageState();
        var service = svc(cfg(60, 8, 10), Instant.parse("2026-01-04T00:00:00Z"), new FakeBrowser());

        assertThrows(IllegalArgumentException.class,
                () -> service.shorten(s, UUID.randomUUID(), "ftp://example.com", 3));
    }

    @Test
    void shorten_rejects_invalid_url() {
        var s = new StorageState();
        var service = svc(cfg(60, 8, 10), Instant.parse("2026-01-04T00:00:00Z"), new FakeBrowser());

        assertThrows(IllegalArgumentException.class,
                () -> service.shorten(s, UUID.randomUUID(), "http://exa mple.com", 3));
    }

    @Test
    void shorten_rejects_limit_le_zero() {
        var s = new StorageState();
        var service = svc(cfg(60, 8, 10), Instant.parse("2026-01-04T00:00:00Z"), new FakeBrowser());

        assertThrows(IllegalArgumentException.class,
                () -> service.shorten(s, UUID.randomUUID(), "https://example.com", 0));
    }

    @Test
    void list_returns_only_owners_links() {
        var s = new StorageState();
        var service = svc(cfg(60, 8, 10), Instant.parse("2026-01-04T00:00:00Z"), new FakeBrowser());

        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();

        service.shorten(s, a, "https://a.com", 3);
        service.shorten(s, b, "https://b.com", 3);
        service.shorten(s, a, "https://a2.com", 3);

        assertEquals(2, service.list(s, a).size());
        assertEquals(1, service.list(s, b).size());
    }

    @Test
    void open_increments_clicks_and_calls_browser() {
        var s = new StorageState();
        var browser = new FakeBrowser();
        var service = svc(cfg(60, 8, 10), Instant.parse("2026-01-04T00:00:00Z"), browser);

        Link l = service.shorten(s, UUID.randomUUID(), "https://example.com", 5);

        service.open(s, l.shortCode);

        assertEquals(1, l.clicks);
        assertEquals(1, browser.calls.get());
        assertEquals("https://example.com", browser.lastUrl);
    }

    @Test
    void open_blocks_when_limit_reached_after_click_and_creates_notification() {
        var s = new StorageState();
        var browser = new FakeBrowser();
        var service = svc(cfg(60, 8, 10), Instant.parse("2026-01-04T00:00:00Z"), browser);

        Link l = service.shorten(s, UUID.randomUUID(), "https://example.com", 1);

        // первый клик достиг лимита
        service.open(s, l.shortCode);

        assertEquals(1, l.clicks);
        assertEquals(LinkStatus.LIMIT_REACHED, l.status);

        // уведомление создано
        assertEquals(1, s.notifications.size());
        assertEquals(NotificationType.LIMIT_REACHED, s.notifications.get(0).type);
    }

    @Test
    void open_throws_on_limit_reached_status() {
        var s = new StorageState();
        var browser = new FakeBrowser();
        var service = svc(cfg(60, 8, 10), Instant.parse("2026-01-04T00:00:00Z"), browser);

        Link l = service.shorten(s, UUID.randomUUID(), "https://example.com", 1);

        service.open(s, l.shortCode);
        assertThrows(IllegalStateException.class, () -> service.open(s, l.shortCode));
        assertEquals(1, browser.calls.get()); // второй раз не открывал
    }

    @Test
    void cleanupExpired_marks_links_expired_and_notifies_once() {
        var s = new StorageState();
        var browser = new FakeBrowser();
        var now = Instant.parse("2026-01-04T00:00:00Z");

        // ttl=10
        var serviceAtCreate = svc(cfg(10, 8, 10), now, browser);
        Link l = serviceAtCreate.shorten(s, UUID.randomUUID(), "https://example.com", 3);

        // время позже ttl
        var serviceLater = svc(cfg(10, 8, 10), now.plusSeconds(11), browser);
        int changed = serviceLater.cleanupExpired(s);

        assertEquals(1, changed);
        assertEquals(LinkStatus.EXPIRED, l.status);
        assertEquals(1, s.notifications.size());
        assertEquals(NotificationType.TTL_EXPIRED, s.notifications.get(0).type);

        // повторный cleanup не должен создавать второе уведомление
        int changed2 = serviceLater.cleanupExpired(s);
        assertEquals(0, changed2);
        assertEquals(1, s.notifications.size());
    }

    @Test
    void open_throws_when_expired() {
        var s = new StorageState();
        var browser = new FakeBrowser();
        var now = Instant.parse("2026-01-04T00:00:00Z");

        var createSvc = svc(cfg(1, 8, 10), now, browser);
        Link l = createSvc.shorten(s, UUID.randomUUID(), "https://example.com", 3);

        var laterSvc = svc(cfg(1, 8, 10), now.plusSeconds(2), browser);

        assertThrows(IllegalStateException.class, () -> laterSvc.open(s, l.shortCode));
        assertEquals(0, browser.calls.get());
    }

    @Test
    void editLimit_owner_only() {
        var s = new StorageState();
        var browser = new FakeBrowser();
        var service = svc(cfg(60, 8, 10), Instant.parse("2026-01-04T00:00:00Z"), browser);

        UUID owner = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        Link l = service.shorten(s, owner, "https://example.com", 5);

        assertThrows(SecurityException.class, () -> service.editLimit(s, other, l.shortCode, 2));
    }

    @Test
    void delete_owner_only() {
        var s = new StorageState();
        var browser = new FakeBrowser();
        var service = svc(cfg(60, 8, 10), Instant.parse("2026-01-04T00:00:00Z"), browser);

        UUID owner = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        Link l = service.shorten(s, owner, "https://example.com", 5);

        assertThrows(SecurityException.class, () -> service.delete(s, other, l.shortCode));
        assertEquals(1, s.links.size());
    }

    @Test
    void delete_removes_link_for_owner() {
        var s = new StorageState();
        var browser = new FakeBrowser();
        var service = svc(cfg(60, 8, 10), Instant.parse("2026-01-04T00:00:00Z"), browser);

        UUID owner = UUID.randomUUID();
        Link l = service.shorten(s, owner, "https://example.com", 5);

        service.delete(s, owner, l.shortCode);

        assertTrue(s.links.isEmpty());
    }

    @Test
    void editLimit_blocks_if_new_limit_le_clicks() {
        var s = new StorageState();
        var browser = new FakeBrowser();
        var service = svc(cfg(60, 8, 10), Instant.parse("2026-01-04T00:00:00Z"), browser);

        UUID owner = UUID.randomUUID();
        Link l = service.shorten(s, owner, "https://example.com", 10);

        service.open(s, l.shortCode);
        service.open(s, l.shortCode);
        assertEquals(2, l.clicks);

        service.editLimit(s, owner, l.shortCode, 2);

        assertEquals(LinkStatus.LIMIT_REACHED, l.status);
        assertTrue(s.notifications.stream().anyMatch(n -> n.type == NotificationType.LIMIT_REACHED));
    }

    @Test
    void unreadNotifications_returns_only_owners_undelivered() {
        var s = new StorageState();
        var browser = new FakeBrowser();
        var now = Instant.parse("2026-01-04T00:00:00Z");

        var service = svc(cfg(1, 8, 10), now, browser);
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();

        service.shorten(s, a, "https://a.com", 1); // пока без уведомления
        service.shorten(s, b, "https://b.com", 1);

        // создадим уведомления: лимит достигнут
        var la = s.links.stream().filter(x -> x.ownerUuid.equals(a)).findFirst().orElseThrow();
        var lb = s.links.stream().filter(x -> x.ownerUuid.equals(b)).findFirst().orElseThrow();

        service.open(s, la.shortCode);
        service.open(s, lb.shortCode);

        assertEquals(1, service.unreadNotifications(s, a).size());
        assertEquals(1, service.unreadNotifications(s, b).size());
    }

    @Test
    void markDelivered_marks_notification() {
        var s = new StorageState();
        var browser = new FakeBrowser();
        var service = svc(cfg(60, 8, 10), Instant.parse("2026-01-04T00:00:00Z"), browser);

        UUID owner = UUID.randomUUID();
        Link l = service.shorten(s, owner, "https://example.com", 1);
        service.open(s, l.shortCode);

        var n = service.unreadNotifications(s, owner).get(0);
        service.markDelivered(s, n.id);

        assertTrue(n.delivered);
        assertTrue(service.unreadNotifications(s, owner).isEmpty());
    }

    @Test
    void different_users_same_url_get_different_short_codes() {
        var s = new StorageState();
        var browser = new FakeBrowser();
        var service = svc(cfg(60, 8, 10), Instant.parse("2026-01-04T00:00:00Z"), browser);

        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();

        Link l1 = service.shorten(s, a, "https://example.com", 3);
        Link l2 = service.shorten(s, b, "https://example.com", 3);

        assertNotEquals(l1.shortCode, l2.shortCode);
    }
}
