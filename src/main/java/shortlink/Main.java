package shortlink;

import picocli.CommandLine;

public class Main {
    public static void main(String[] args) {
        int code = new CommandLine(new Cli()).execute(args);
        System.exit(code);
    }
}
