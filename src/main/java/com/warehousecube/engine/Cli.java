package com.warehousecube.engine;

import com.warehousecube.util.Py;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Command line: plan a load from a CSV of items.
 *
 * <pre>
 *     items.csv --truck 1360 245 270 --mode balanced --out plan.csv
 * </pre>
 */
public final class Cli {
    private Cli() {
    }

    static final String PROG = "__main__.py";

    static final String USAGE = """
            usage: __main__.py [-h] [--truck L W H] [--max-weight MAX_WEIGHT]
                               [--mode {max_volume,max_items,max_priority,min_length,weight_balance,delivery_stop,max_orders,fast_loading,balanced}]
                               [--geometric] [--time TIME] [--out OUT]
                               items_csv
            """;

    static final String HELP = USAGE + """

            Plan a truck load from a CSV of items.

            positional arguments:
              items_csv

            options:
              -h, --help            show this help message and exit
              --truck L W H         inside dimensions in cm
              --max-weight MAX_WEIGHT
                                    payload limit in kg
              --mode {max_volume,max_items,max_priority,min_length,weight_balance,delivery_stop,max_orders,fast_loading,balanced}
              --geometric           v1 rules: geometry and support only, no loading-access
                                    check
              --time TIME           seconds to spend trying variants
              --out OUT             write the loading plan to this CSV
            """;

    /** Ends the run with an exit code. */
    private static final class Exit extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final int code;

        Exit(int code) {
            super(null, null, false, false);
            this.code = code;
        }
    }

    /** One option: its names, how many values it takes, and the name shown in messages. */
    private record Option(String dest, List<String> names, int nargs, boolean number) {
        String shown() {
            return String.join("/", names);
        }
    }

    private static final List<Option> OPTIONS = List.of(
            new Option("help", List.of("-h", "--help"), 0, false),
            new Option("truck", List.of("--truck"), 3, true),
            new Option("max_weight", List.of("--max-weight"), 1, true),
            new Option("mode", List.of("--mode"), 1, false),
            new Option("geometric", List.of("--geometric"), 0, false),
            new Option("time", List.of("--time"), 1, true),
            new Option("out", List.of("--out"), 1, false));

    private static final Map<String, Option> BY_NAME = new LinkedHashMap<>();

    static {
        for (Option o : OPTIONS) {
            for (String n : o.names()) {
                BY_NAME.put(n, o);
            }
        }
    }

    private static final Pattern NEGATIVE_NUMBER = Pattern.compile("^(?:-\\p{Nd}+|-\\p{Nd}*\\.\\p{Nd}+)\\n?\\z");

    /** An argument read as an option: which one (null: not a known one), as written, and a value given with "=". */
    private record Found(Option option, String written, String explicit) {
    }

    /** The parsed arguments. */
    private static final class Args {
        String itemsCsv;
        double[] truck = {1360, 245, 270};
        Double maxWeight;
        String mode = "max_volume";
        boolean geometric;
        double time = 10.0;
        String out;
    }

    private static final class Parser {
        final String[] argv;
        final PrintStream out;
        final PrintStream err;
        final Found[] found;
        final char[] kinds;
        final Args args = new Args();
        final List<String> extras = new ArrayList<>();
        boolean positionalLeft = true;

        Parser(String[] argv, PrintStream out, PrintStream err) {
            this.argv = argv;
            this.out = out;
            this.err = err;
            this.found = new Found[argv.length];
            this.kinds = new char[argv.length];
        }

        Exit error(String message) {
            err.print(USAGE.replace("\n", System.lineSeparator()));
            err.println(PROG + ": error: " + message);
            return new Exit(2);
        }

        Exit error(Option o, String message) {
            return error("argument " + o.shown() + ": " + message);
        }

        /** Reads an argument as an option, or null when it is a value. */
        Found asOption(String arg) {
            if (arg.isEmpty() || arg.charAt(0) != '-') {
                return null;
            }
            if (BY_NAME.containsKey(arg)) {
                return new Found(BY_NAME.get(arg), arg, null);
            }
            if (arg.length() == 1) {
                return null;
            }
            int eq = arg.indexOf('=');
            if (eq >= 0 && BY_NAME.containsKey(arg.substring(0, eq))) {
                return new Found(BY_NAME.get(arg.substring(0, eq)), arg.substring(0, eq), arg.substring(eq + 1));
            }
            // a name may be shortened as long as it stays unambiguous
            List<Found> matches = new ArrayList<>();
            if (arg.charAt(1) == '-') {
                String prefix = eq >= 0 ? arg.substring(0, eq) : arg;
                String explicit = eq >= 0 ? arg.substring(eq + 1) : null;
                for (String name : BY_NAME.keySet()) {
                    if (name.startsWith(prefix)) {
                        matches.add(new Found(BY_NAME.get(name), name, explicit));
                    }
                }
            } else {
                String shortName = arg.substring(0, 2);
                for (String name : BY_NAME.keySet()) {
                    if (name.equals(shortName)) {
                        matches.add(new Found(BY_NAME.get(name), name, arg.substring(2)));
                    } else if (name.startsWith(arg)) {
                        matches.add(new Found(BY_NAME.get(name), name, null));
                    }
                }
            }
            if (matches.size() > 1) {
                List<String> names = new ArrayList<>();
                for (Found m : matches) {
                    names.add(m.written());
                }
                throw error("ambiguous option: " + arg + " could match " + String.join(", ", names));
            }
            if (matches.size() == 1) {
                return matches.get(0);
            }
            if (NEGATIVE_NUMBER.matcher(arg).find()) {
                return null;
            }
            if (arg.indexOf(' ') >= 0) {
                return null;
            }
            return new Found(null, arg, null);
        }

        /** Takes the items file from the arguments at {@code start}, if it is there; returns where to go on. */
        int positional(int start) {
            if (!positionalLeft) {
                return start;
            }
            int i = start;
            while (i < argv.length && kinds[i] == '-') {
                i++;
            }
            if (i >= argv.length || kinds[i] != 'A') {
                return start;
            }
            i++;
            while (i < argv.length && kinds[i] == '-') {
                i++;
            }
            List<String> values = new ArrayList<>(List.of(argv).subList(start, i));
            values.remove("--");
            args.itemsCsv = values.get(0);
            positionalLeft = false;
            return i;
        }

        double number(Option o, String text) {
            try {
                return toFloat(text);
            } catch (NumberFormatException e) {
                throw error(o, "invalid float value: " + CsvIo.quoted(text));
            }
        }

        void take(Option o, List<String> values) {
            switch (o.dest()) {
                case "help" -> {
                    out.print(HELP.replace("\n", System.lineSeparator()));
                    throw new Exit(0);
                }
                case "truck" -> {
                    double[] t = new double[3];
                    for (int k = 0; k < 3; k++) {
                        t[k] = number(o, values.get(k));
                    }
                    args.truck = t;
                }
                case "max_weight" -> args.maxWeight = number(o, values.get(0));
                case "mode" -> {
                    String v = values.get(0);
                    if (!Models.MODES.contains(v)) {
                        List<String> choices = new ArrayList<>();
                        for (String m : Models.MODES) {
                            choices.add(CsvIo.quoted(m));
                        }
                        throw error(o, "invalid choice: " + CsvIo.quoted(v) + " (choose from "
                                + String.join(", ", choices) + ")");
                    }
                    args.mode = v;
                }
                case "geometric" -> args.geometric = true;
                case "time" -> args.time = number(o, values.get(0));
                case "out" -> args.out = values.get(0);
                default -> throw new IllegalStateException(o.dest());
            }
        }

        private static String expected(Option o) {
            return o.nargs() == 1 ? "expected one argument" : "expected " + o.nargs() + " arguments";
        }

        /** Handles the option at {@code start} and its values; returns where to go on. */
        int optional(int start) {
            Found f = found[start];
            if (f.option() == null) {
                extras.add(argv[start]);
                return start + 1;
            }
            Option o = f.option();
            String written = f.written();
            String explicit = f.explicit();
            List<Option> before = new ArrayList<>();
            int stop;
            List<String> values;
            while (true) {
                if (explicit != null) {
                    if (o.nargs() == 0 && written.charAt(1) != '-' && !explicit.isEmpty()) {
                        // a one-letter option without a value: the rest may be more one-letter options
                        before.add(o);
                        written = "-" + explicit.charAt(0);
                        String rest = explicit.length() > 1 ? explicit.substring(1) : null;
                        if (BY_NAME.containsKey(written)) {
                            o = BY_NAME.get(written);
                            explicit = rest;
                        } else {
                            throw error(o, "ignored explicit argument " + CsvIo.quoted(explicit));
                        }
                    } else if (o.nargs() == 1) {
                        stop = start + 1;
                        values = List.of(explicit);
                        break;
                    } else if (o.nargs() > 1) {
                        throw error(o, expected(o));
                    } else {
                        throw error(o, "ignored explicit argument " + CsvIo.quoted(explicit));
                    }
                } else {
                    int from = start + 1;
                    for (int k = 0; k < o.nargs(); k++) {
                        if (from + k >= argv.length || kinds[from + k] != 'A') {
                            throw error(o, expected(o));
                        }
                    }
                    stop = from + o.nargs();
                    values = List.of(argv).subList(from, stop);
                    break;
                }
            }
            for (Option earlier : before) {
                take(earlier, List.of());
            }
            take(o, values);
            return stop;
        }

        Args parse() {
            boolean valuesOnly = false;
            int lastOption = -1;
            for (int i = 0; i < argv.length; i++) {
                if (valuesOnly) {
                    kinds[i] = 'A';
                } else if (argv[i].equals("--")) {
                    kinds[i] = '-';
                    valuesOnly = true;
                } else {
                    found[i] = asOption(argv[i]);
                    kinds[i] = found[i] == null ? 'A' : 'O';
                    if (found[i] != null) {
                        lastOption = i;
                    }
                }
            }
            int start = 0;
            while (start <= lastOption) {
                int nextOption = start;
                while (kinds[nextOption] != 'O') {
                    nextOption++;
                }
                int end = positional(start);
                if (end > start) {
                    start = end;
                    continue;
                }
                if (kinds[start] != 'O') {
                    extras.addAll(List.of(argv).subList(start, nextOption));
                    start = nextOption;
                }
                start = optional(start);
            }
            int stop = positional(start);
            extras.addAll(List.of(argv).subList(stop, argv.length));
            if (positionalLeft) {
                throw error("the following arguments are required: items_csv");
            }
            if (!extras.isEmpty()) {
                throw error("unrecognized arguments: " + String.join(" ", extras));
            }
            return args;
        }
    }

    /** The number an argument spells; white space around it does not count. */
    private static double toFloat(String text) {
        boolean ascii = true;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) >= 0x80) {
                ascii = false;
                break;
            }
        }
        String s;
        if (ascii) {
            int a = 0;
            int b = text.length();
            while (a < b && (text.charAt(a) == ' ' || (text.charAt(a) >= 0x09 && text.charAt(a) <= 0x0D))) {
                a++;
            }
            while (b > a && (text.charAt(b - 1) == ' ' || (text.charAt(b - 1) >= 0x09 && text.charAt(b - 1) <= 0x0D))) {
                b--;
            }
            s = text.substring(a, b);
        } else {
            s = CsvIo.strip(text);
        }
        return CsvIo.toFloat(s);
    }

    /** Runs the command and returns its exit code. Output goes to {@code out}, usage errors to {@code err}. */
    public static int run(String[] argv, PrintStream out, PrintStream err) {
        Args a;
        try {
            a = new Parser(argv, out, err).parse();
        } catch (Exit e) {
            return e.code;
        }

        Truck truck = new Truck(a.truck[0], a.truck[1], a.truck[2]);
        if (a.maxWeight != null && a.maxWeight != 0.0) {
            truck.maxWeight = a.maxWeight;
        }
        List<ItemType> items;
        try {
            items = CsvIo.readItemsCsv(a.itemsCsv);
        } catch (CsvIo.CsvError e) {
            for (Map<String, Object> error : e.errors) {
                String where = Py.truthy(error.get("row")) ? "row " + Py.str(error.get("row")) + ": " : "";
                out.println(a.itemsCsv + ": " + where + error.get("field") + " " + error.get("message"));
            }
            return 2;
        }
        PackOptions opts = a.geometric ? PackOptions.legacy() : new PackOptions();
        opts.mode = a.mode;
        opts.timeLimit = a.time;
        Optimization run = Optimizer.optimize(truck, items, opts);
        PackResult res = run.best;
        for (Placement p : res.placements) {
            out.println("Step " + p.step + ": " + Instructions.describe(p, truck).replace("\n", " "));
        }
        out.println();
        out.println("Loaded " + res.placements.size() + " boxes, " + Py.fixed(res.volumeUtilization() * 100, 1)
                + "% of volume, strategy: " + res.strategy);
        for (PackResult.Left left : res.unplaced) {
            out.println("Not loaded: " + left.count() + " x " + left.item().name + " (" + left.item().itemId + ")");
        }
        Map<String, Object> v = res.validation;
        out.println("Plan check: " + (Py.truthy(v.get("ok")) ? "passed" : "FAILED") + " (" + run.variantsRun
                + " variants in " + Py.fixed(run.elapsed, 2) + " s)");
        for (String note : run.notes) {
            out.println("Note: " + note);
        }
        if (a.out != null && !a.out.isEmpty()) {
            CsvIo.writePlanCsv(res, a.out);
        }
        return 0;
    }

    public static void main(String[] args) {
        int code = run(args, System.out, System.err);
        System.out.flush();
        System.exit(code);
    }
}
