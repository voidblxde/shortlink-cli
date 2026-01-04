package shortlink;

import picocli.CommandLine;
import picocli.CommandLine.*;

import shortlink.Models.Link;
import shortlink.Models.Notification;

import java.util.List;
import java.util.UUID;

@Command(
        name = "shortlink",
        mixinStandardHelpOptions = true,
        version = "shortlink-cli 1.0",
        description = "CLI сервис сокращения ссылок (лимит переходов, TTL, уведомления).",
        subcommands = {
                Cli.User.class,
                Cli.Shorten.class,
                Cli.ListCmd.class,
                Cli.Open.class,
                Cli.Edit.class,
                Cli.Delete.class,
                Cli.Notifications.class
        }
)
public class Cli implements Runnable {

    final Config cfg = Config.load();
    final Store store = new Store(cfg.storageFile);
    final LinkService service = new LinkService(cfg);

    @Override
    public void run() {
        CommandLine.usage(this, System.out);
    }

    // ------------- user -------------
    @Command(name = "user", description = "Команды пользователя", subcommands = {User.Show.class, User.Use.class})
    static class User implements Runnable {
        @ParentCommand Cli root;

        @Override public void run() { CommandLine.usage(this, System.out); }

        @Command(name = "show", description = "Показать текущий UUID пользователя")
        static class Show implements Runnable {
            @ParentCommand User parent;
            public void run() {
                StorageState s = parent.root.store.load();
                UUID u = parent.root.service.ensureUser(s);
                parent.root.store.save(s);
                System.out.println(u);
            }
        }

        @Command(name = "use", description = "Переключиться на UUID пользователя")
        static class Use implements Runnable {
            @ParentCommand User parent;

            @Parameters(index = "0", description = "UUID пользователя")
            UUID uuid;

            public void run() {
                StorageState s = parent.root.store.load();
                parent.root.service.useUser(s, uuid);
                parent.root.store.save(s);
                System.out.println("OK, active user = " + uuid);
            }
        }
    }

    // ------------- shorten -------------
    @Command(name = "shorten", description = "Сократить ссылку")
    static class Shorten implements Runnable {
        @ParentCommand Cli root;

        @Parameters(index = "0", description = "Длинный URL (http/https)")
        String url;

        @Option(names = {"-l", "--limit"}, description = "Лимит переходов (по умолчанию из конфига)")
        Integer limit;

        @Override
        public void run() {
            StorageState s = root.store.load();
            UUID user = root.service.ensureUser(s);

            Link link = root.service.shorten(s, user, url, limit);

            root.store.save(s);

            System.out.println("OK");
            System.out.println("short: " + root.cfg.baseUrl + "/" + link.shortCode);
            System.out.println("code:  " + link.shortCode);
            System.out.println("url:   " + link.originalUrl);
            System.out.println("ttl:   " + link.expiresAt);
            System.out.println("limit: " + link.maxClicks);
        }
    }

    // ------------- list -------------
    @Command(name = "list", description = "Показать все свои ссылки")
    static class ListCmd implements Runnable {
        @ParentCommand Cli root;

        @Override
        public void run() {
            StorageState s = root.store.load();
            UUID user = root.service.ensureUser(s);

            List<Link> links = root.service.list(s, user);
            root.store.save(s);

            if (links.isEmpty()) {
                System.out.println("Ссылок нет.");
                return;
            }

            for (Link l : links) {
                System.out.println("- " + root.cfg.baseUrl + "/" + l.shortCode
                        + " | clicks " + l.clicks + "/" + l.maxClicks
                        + " | expires " + l.expiresAt
                        + " | " + l.originalUrl);
            }
        }
    }

    // ------------- open -------------
    @Command(name = "open", description = "Открыть короткую ссылку в браузере")
    static class Open implements Runnable {
        @ParentCommand Cli root;

        @Parameters(index = "0", description = "shortCode (например, Ab12CdEF)")
        String code;

        @Override
        public void run() {
            StorageState s = root.store.load();
            root.service.ensureUser(s);

            root.service.open(s, code);
            root.store.save(s);

            System.out.println("Opened: " + code);
        }
    }

    // ------------- edit -------------
    @Command(name = "edit", description = "Изменить параметры ссылки (владелец)")
    static class Edit implements Runnable {
        @ParentCommand Cli root;

        @Parameters(index = "0", description = "shortCode")
        String code;

        @Option(names = {"-l", "--limit"}, required = true, description = "Новый лимит переходов")
        int limit;

        @Override
        public void run() {
            StorageState s = root.store.load();
            UUID user = root.service.ensureUser(s);

            root.service.editLimit(s, user, code, limit);
            root.store.save(s);

            System.out.println("OK: limit updated");
        }
    }

    // ------------- delete -------------
    @Command(name = "delete", description = "Удалить ссылку (владелец)")
    static class Delete implements Runnable {
        @ParentCommand Cli root;

        @Parameters(index = "0", description = "shortCode")
        String code;

        @Override
        public void run() {
            StorageState s = root.store.load();
            UUID user = root.service.ensureUser(s);

            root.service.delete(s, user, code);
            root.store.save(s);

            System.out.println("OK: deleted " + code);
        }
    }

    // ------------- notifications -------------
    @Command(name = "notifications", description = "Показать непрочитанные уведомления")
    static class Notifications implements Runnable {
        @ParentCommand Cli root;

        @Override
        public void run() {
            StorageState s = root.store.load();
            UUID user = root.service.ensureUser(s);

            List<Notification> ns = root.service.unreadNotifications(s, user);
            if (ns.isEmpty()) {
                System.out.println("Нет уведомлений.");
                root.store.save(s);
                return;
            }

            for (Notification n : ns) {
                System.out.println("- " + n.message);
                root.service.markDelivered(s, n.id);
            }

            root.store.save(s);
        }
    }
}
