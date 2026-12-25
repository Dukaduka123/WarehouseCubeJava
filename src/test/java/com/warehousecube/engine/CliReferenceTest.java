package com.warehousecube.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.testing.Golden;
import com.warehousecube.util.Py;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The command line against reference results (parity/make_engine_rest_golden.py): what it prints,
 * its exit code and the files it writes, for runs that plan a load, runs with freight lists that
 * cannot be used, and arguments that are refused.
 *
 * <p>Each run is a program of its own, started in a folder that holds the freight lists, as the
 * reference runs were. The only thing not compared is the number of seconds in "N variants in
 * S s"; the number of variants is, and the freight lists are small enough for every search to
 * finish far inside the default limit of ten seconds.
 */
class CliReferenceTest {

    private static final Pattern ELAPSED = Pattern.compile("variants in \\d+\\.\\d\\d s\\)");

    private static final Map<String, String> FILES = new LinkedHashMap<>();

    static {
        FILES.put("ok.csv", "id,name,length,width,height,quantity\nA,Box,60,40,40,3\n");
        FILES.put("mixed.csv", "id,name,length,width,height,weight,quantity,rotation,type,stop\n"
                + "PAL,Pallet,120,100,110,320,4,upright,pallet,2\nBOX,\"Box, large\",60,40,40,12,40,,,1\n"
                + "TUBE,Tube,280,15,15,18,6,,,\nHUGE,Too big,900,300,300,5,2,,,\nDRUM,Drum,60,60,90,150,5,fixed,irregular,\n");
        FILES.put("bad.csv", "id,length,width,height,quantity\nA,x,2,3,1.5\nB,1,2,,\n");
        FILES.put("nocols.csv", "id,name\nA,B\n");
        FILES.put("semi.csv", "id;length;width;height;weight\nA;60,5;40;40;12,5\nB;30;30;30;3\n");
        FILES.put("bom.csv", "\ufeffid,name,length,width,height,quantity\nA,Caf\u00e9,60,40,40,2\n");
        FILES.put("zero.csv", "id,length,width,height\nA,0,2,3\n");
        FILES.put("empty.csv", "");
    }


    /** Runs the command line as a program of its own in {@code dir}. */
    private static Map<String, Object> run(Path dir, List<String> argv, Map<String, Object> expected) {
        try {
            for (Map.Entry<String, String> f : FILES.entrySet()) {
                Files.write(dir.resolve(f.getKey()), f.getValue().getBytes(StandardCharsets.UTF_8));
            }
            List<String> command = new ArrayList<>();
            command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
            command.add("-cp");
            // the program starts in another folder: name the place its classes are in from the root
            command.add(new File(Cli.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                    .getAbsolutePath());
            command.add(Cli.class.getName());
            command.addAll(argv);
            Path outFile = Files.createTempFile("cli", ".out");
            Path errFile = Files.createTempFile("cli", ".err");
            Process p = new ProcessBuilder(command).directory(dir.toFile()).redirectOutput(outFile.toFile())
                    .redirectError(errFile.toFile()).start();
            p.getOutputStream().close();
            int code = p.waitFor();
            // a program whose output is not a console writes in the system's character set
            Charset console = Charset.forName(System.getProperty("native.encoding"));
            String stdout = new String(Files.readAllBytes(outFile), console).replace("\r\n", "\n");
            String stderr = new String(Files.readAllBytes(errFile), console).replace("\r\n", "\n");
            Files.delete(outFile);
            Files.delete(errFile);
            Map<String, Object> got = new LinkedHashMap<>();
            got.put("argv", new ArrayList<Object>(argv));
            got.put("exit", (long) code);
            got.put("stdout", ELAPSED.matcher(stdout).replaceAll("variants in X s)"));
            if (expected.containsKey("raised")) {
                // the run ended with an error that nothing caught; it is named on the error output
                String raised = Py.s(expected.get("raised"));
                String wanted = raised.startsWith("ValueError: ")
                        ? "java.lang.IllegalArgumentException: " + raised.substring("ValueError: ".length())
                        : raised.startsWith("FileNotFoundError: ") || raised.startsWith("PermissionError: ")
                        ? "java.io.UncheckedIOException: " : "an error of a kind this test does not know: " + raised;
                got.put("raised", stderr.contains(wanted) ? raised : stderr);
            } else {
                got.put("stderr", stderr);
            }
            Map<String, Object> written = new TreeMap<>();
            try (Stream<Path> list = Files.list(dir)) {
                for (Path f : (Iterable<Path>) list::iterator) {
                    String name = f.getFileName().toString();
                    if (!FILES.containsKey(name)) {
                        written.put(name, new String(Files.readAllBytes(f), StandardCharsets.UTF_8));
                    }
                    Files.delete(f);
                }
            }
            got.put("written", new LinkedHashMap<>(written));
            return got;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (java.net.URISyntaxException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Test
    void runsOfTheCommandLine(@TempDir Path tmp) {
        List<Object> cases = Py.list(Golden.load("engine/cli.json"));
        List<Object> wrapped = new ArrayList<>();
        for (Object o : cases) {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("argv", Py.map(o).get("argv"));
            c.put("expected", o);
            wrapped.add(c);
        }
        int n = RestCases.replay("cli.json", wrapped, c -> {
            List<String> argv = EngineCases.texts(c.get("argv"));
            return run(tmp, argv, Py.map(c.get("expected")));
        });
        assertTrue(n >= 60, "cases: " + n);
    }

    @Test
    void theSameRunInsideThisProgram(@TempDir Path tmp) throws IOException {
        Path items = tmp.resolve("ok.csv");
        Files.write(items, FILES.get("ok.csv").getBytes(StandardCharsets.UTF_8));
        Path plan = tmp.resolve("plan.csv");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = Cli.run(new String[] {items.toString(), "--out", plan.toString(), "--time", "600"},
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        assertEquals(0, code);
        assertEquals("", err.toString(StandardCharsets.UTF_8));
        String text = out.toString(StandardCharsets.UTF_8).replace(System.lineSeparator(), "\n");
        assertTrue(text.contains("\n\nLoaded 3 boxes, "), text);
        assertTrue(text.contains("Plan check: passed ("), text);
        assertTrue(!text.contains("Note: Tried"), text);
        assertTrue(Files.readString(plan).startsWith("step,item_id,name,unit,"));
        assertTrue(new File(plan.toString()).length() > 100);

        out.reset();
        assertEquals(2, Cli.run(new String[] {"--mode"}, new PrintStream(out), new PrintStream(err)));
        assertEquals("", out.toString(StandardCharsets.UTF_8));
        assertTrue(err.toString(StandardCharsets.UTF_8).contains("error: argument --mode: expected one argument"));
    }
}
