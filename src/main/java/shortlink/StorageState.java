package shortlink;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class StorageState {
    public UUID activeUserUuid;
    public List<Models.Link> links = new ArrayList<>();
    public List<Models.Notification> notifications = new ArrayList<>();
}
