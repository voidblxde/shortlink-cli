package shortlink;

import java.time.Instant;
import java.util.UUID;

public class Models {

    public enum LinkStatus {
        ACTIVE,
        EXPIRED,
        LIMIT_REACHED
    }

    public static class Link {
        public UUID id;
        public UUID ownerUuid;

        public String originalUrl;
        public String shortCode;

        public Instant createdAt;
        public Instant expiresAt;

        public int maxClicks;
        public int clicks;

        public LinkStatus status;

        public boolean isExpired(Instant now) {
            return expiresAt != null && now.isAfter(expiresAt);
        }

        public boolean isLimitReached() {
            return maxClicks > 0 && clicks >= maxClicks;
        }
    }

    public enum NotificationType {
        TTL_EXPIRED,
        LIMIT_REACHED
    }

    public static class Notification {
        public UUID id;
        public UUID ownerUuid;
        public NotificationType type;
        public String shortCode;
        public String message;
        public Instant createdAt;
        public boolean delivered;
    }
}
