package com.warehousecube.ui.wh;

import com.warehousecube.io.Storage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * The loader's phone without the window, for looking at the page and trying it from another
 * device: opens a project (a copy: it is never saved), makes sure it has an approved loading
 * plan, switches the page on and prints its address. Runs until the process is stopped.
 *
 * <pre>
 * PhoneDemo --out DIR [--offline] [--host ADDRESS] [file.warehousecube]
 * </pre>
 *
 * Without a file it uses a project of its own: twelve pallets that leave gaps for airbags.
 * {@code --offline} also saves the page for offline use into DIR. {@code --host} names the
 * address to print instead of the ones this computer has. The environment variable
 * {@code WAREHOUSECUBE_DATA_DIR} must name a scratch folder.
 */
public final class PhoneDemo {
    private PhoneDemo() {
    }

    public static void main(String[] args) throws Exception {
        if (System.getenv("WAREHOUSECUBE_DATA_DIR") == null) {
            throw new IllegalStateException("Set WAREHOUSECUBE_DATA_DIR to a scratch folder: the user's own settings must not be touched");
        }
        String out = "target/phone-demo";
        String project = null;
        String host = null;
        boolean offline = false;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--out" -> out = args[++i];
                case "--host" -> host = args[++i];
                case "--offline" -> offline = true;
                default -> project = args[i];
            }
        }
        Path folder = Path.of(out).toAbsolutePath();
        Files.createDirectories(folder);
        PhoneBench bench = new PhoneBench(folder);
        bench.open(project == null ? bench.ownProject(12) : Storage.resolved(project));
        bench.approvedPlan();
        PhoneLink link = bench.link();
        List<String> hosts = host == null ? com.warehousecube.app.PhoneServer.addresses() : List.of(host);
        bench.loop.run(() -> link.start(hosts));
        if (!bench.loop.on(link::running)) {
            System.out.println("NOT STARTED: " + bench.loop.on(link::error));
            System.exit(1);
        }
        // the airbags arrive a moment after the plan
        bench.loop.until(() -> bench.state().get("plan") != null && com.warehousecube.ui.lib.Docs.map(bench.state(), "plan").containsKey("airbags"), 5_000);
        System.out.println("URL " + bench.loop.on(link::url));
        for (String other : bench.loop.on(link::otherUrls)) {
            System.out.println("ALSO " + other);
        }
        if (offline) {
            String[] saved = {null};
            boolean[] done = {false};
            bench.loop.run(() -> link.saveOffline().thenRun(path -> {
                saved[0] = path;
                done[0] = true;
            }));
            bench.loop.until(() -> done[0], 30_000);
            System.out.println("OFFLINE " + saved[0]);
        }
        System.out.println("READY");
        System.out.flush();
        Thread.currentThread().join();
    }
}
