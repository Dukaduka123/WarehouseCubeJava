import Foundation

// PORT: helper. Java's `PrintStream`, as far as the command line uses it: text goes to a function
// that takes it (standard output, standard error, or a test that collects it).
public final class PrintStream {
    private let write: (String) -> Void

    public init(_ write: @escaping (String) -> Void) {
        self.write = write
    }

    public func print(_ s: String) {
        write(s)
    }

    public func println(_ s: String) {
        write(s + "\n")
    }

    public func println() {
        write("\n")
    }

    public func flush() {
        // nothing is held back: every text is handed on at once
    }

    /** Java's `System.out`. */
    public static let out = PrintStream { s in
        FileHandle.standardOutput.write(Data(s.utf8))
    }

    /** Java's `System.err`. */
    public static let err = PrintStream { s in
        FileHandle.standardError.write(Data(s.utf8))
    }
}

/**
 * Command line: plan a load from a CSV of items.
 *
 *     items.csv --truck 1360 245 270 --mode balanced --out plan.csv
 */
public enum Cli {

    static let PROG = "__main__.py"

    // PORT: Java's `System.lineSeparator()`.
    private static let LINE_SEPARATOR = "\n"

    // PORT: the Java writes USAGE and HELP as text blocks; here they are put together line by
    // line, with runs of spaces spelled as a number, so that no space can be lost. The texts are
    // the same, each line ending in "\n".
    private static func spaces(_ n: Int) -> String {
        return String(repeating: " ", count: n)
    }

    private static let MODE_CHOICES =
            "{max_volume,max_items,max_priority,min_length,weight_balance,delivery_stop,max_orders,fast_loading,balanced}"

    static let USAGE: String = {
        var s = "usage: __main__.py [-h] [--truck L W H] [--max-weight MAX_WEIGHT]\n"
        s += spaces(19) + "[--mode " + MODE_CHOICES + "]\n"
        s += spaces(19) + "[--geometric] [--time TIME] [--out OUT]\n"
        s += spaces(19) + "items_csv\n"
        return s
    }()

    static let HELP: String = {
        var s = USAGE
        s += "\n"
        s += "Plan a truck load from a CSV of items.\n"
        s += "\n"
        s += "positional arguments:\n"
        s += "  items_csv\n"
        s += "\n"
        s += "options:\n"
        s += "  -h, --help" + spaces(12) + "show this help message and exit\n"
        s += "  --truck L W H" + spaces(9) + "inside dimensions in cm\n"
        s += "  --max-weight MAX_WEIGHT\n"
        s += spaces(24) + "payload limit in kg\n"
        s += "  --mode " + MODE_CHOICES + "\n"
        s += "  --geometric" + spaces(11) + "v1 rules: geometry and support only, no loading-access\n"
        s += spaces(24) + "check\n"
        s += "  --time TIME" + spaces(11) + "seconds to spend trying variants\n"
        s += "  --out OUT" + spaces(13) + "write the loading plan to this CSV\n"
        return s
    }()

    /** Ends the run with an exit code. */
    private final class Exit: JException {
        let code: Int

        init(_ code: Int) {
            self.code = code
            super.init(nil, nil)
        }
    }

    /** One option: its names, how many values it takes, and the name shown in messages. */
    private final class Option {
        let dest: String
        let names: JList<String>
        let nargs: Int
        let number: Bool

        init(_ dest: String, _ names: JList<String>, _ nargs: Int, _ number: Bool) {
            self.dest = dest
            self.names = names
            self.nargs = nargs
            self.number = number
        }

        func shown() -> String {
            return jJoin("/", names)
        }
    }

    private static let OPTIONS: JList<Option> = JList<Option>.of(
            Option("help", JList<String>.of("-h", "--help"), 0, false),
            Option("truck", JList<String>.of("--truck"), 3, true),
            Option("max_weight", JList<String>.of("--max-weight"), 1, true),
            Option("mode", JList<String>.of("--mode"), 1, false),
            Option("geometric", JList<String>.of("--geometric"), 0, false),
            Option("time", JList<String>.of("--time"), 1, true),
            Option("out", JList<String>.of("--out"), 1, false))

    private static let BY_NAME: JMap<String, Option> = {
        let m = JMap<String, Option>()
        for o in OPTIONS {
            for n in o.names {
                m.put(n, o)
            }
        }
        return m
    }()

    private static let NEGATIVE_NUMBER = JPattern.compile("^(?:-\\p{Nd}+|-\\p{Nd}*\\.\\p{Nd}+)\\n?\\z")

    /** An argument read as an option: which one (null: not a known one), as written, and a value given with "=". */
    private final class Found {
        let option: Option?
        let written: String
        let explicit: String?

        init(_ option: Option?, _ written: String, _ explicit: String?) {
            self.option = option
            self.written = written
            self.explicit = explicit
        }
    }

    /** The parsed arguments. */
    private final class Args {
        var itemsCsv: String? = nil
        var truck: JList<Double> = JList<Double>.of(1360.0, 245.0, 270.0)
        var maxWeight: Double? = nil
        var mode: String = "max_volume"
        var geometric: Bool = false
        var time: Double = 10.0
        var out: String? = nil
    }

    private final class Parser {
        let argv: JList<String>
        let out: PrintStream
        let err: PrintStream
        let found: JList<Found?>
        // 'A' (65): a value, 'O' (79): an option, '-' (45): the "--" that ends the options
        let kinds: JList<UInt16>
        let args = Args()
        let extras = JList<String>()
        var positionalLeft = true

        init(_ argv: JList<String>, _ out: PrintStream, _ err: PrintStream) {
            self.argv = argv
            self.out = out
            self.err = err
            self.found = JList<Found?>(repeating: nil, count: argv.length)
            self.kinds = JList<UInt16>(repeating: 0, count: argv.length)
        }

        func error(_ message: String) -> Exit {
            err.print(Cli.USAGE.jReplace("\n", Cli.LINE_SEPARATOR))
            err.println(Cli.PROG + ": error: " + message)
            return Exit(2)
        }

        func error(_ o: Option, _ message: String) -> Exit {
            return error("argument " + o.shown() + ": " + message)
        }

        /** Reads an argument as an option, or null when it is a value. */
        func asOption(_ arg: String) throws -> Found? {
            if arg.isEmpty || arg.jCharAt(0) != 45 {             // '-'
                return nil
            }
            if Cli.BY_NAME.containsKey(arg) {
                return Found(Cli.BY_NAME.get(arg), arg, nil)
            }
            if arg.jLength() == 1 {
                return nil
            }
            let eq = arg.jIndexOf("=")
            if eq >= 0 && Cli.BY_NAME.containsKey(arg.jSubstring(0, eq)) {
                return Found(Cli.BY_NAME.get(arg.jSubstring(0, eq)), arg.jSubstring(0, eq), arg.jSubstring(eq + 1))
            }
            // a name may be shortened as long as it stays unambiguous
            let matches = JList<Found>()
            if arg.jCharAt(1) == 45 {                            // '-'
                let prefix: String = eq >= 0 ? arg.jSubstring(0, eq) : arg
                let explicit: String? = eq >= 0 ? arg.jSubstring(eq + 1) : nil
                for name in Cli.BY_NAME.keySet() {
                    if name.jStartsWith(prefix) {
                        matches.add(Found(Cli.BY_NAME.get(name), name, explicit))
                    }
                }
            } else {
                let shortName = arg.jSubstring(0, 2)
                for name in Cli.BY_NAME.keySet() {
                    if name == shortName {
                        matches.add(Found(Cli.BY_NAME.get(name), name, arg.jSubstring(2)))
                    } else if name.jStartsWith(arg) {
                        matches.add(Found(Cli.BY_NAME.get(name), name, nil))
                    }
                }
            }
            if matches.size() > 1 {
                let names = JList<String>()
                for m in matches {
                    names.add(m.written)
                }
                throw error("ambiguous option: " + arg + " could match " + jJoin(", ", names))
            }
            if matches.size() == 1 {
                return matches.get(0)
            }
            if Cli.NEGATIVE_NUMBER.matcher(arg).find() {
                return nil
            }
            if arg.jIndexOf(" ") >= 0 {
                return nil
            }
            return Found(nil, arg, nil)
        }

        /** Takes the items file from the arguments at `start`, if it is there; returns where to go on. */
        func positional(_ start: Int) -> Int {
            if !positionalLeft {
                return start
            }
            var i = start
            while i < argv.length && kinds[i] == 45 {            // '-'
                i += 1
            }
            if i >= argv.length || kinds[i] != 65 {              // 'A'
                return start
            }
            i += 1
            while i < argv.length && kinds[i] == 45 {
                i += 1
            }
            let values = argv.subList(start, i)
            values.removeValue("--")
            args.itemsCsv = values.get(0)
            positionalLeft = false
            return i
        }

        func number(_ o: Option, _ text: String) throws -> Double {
            do {
                return try Cli.toFloat(text)
            } catch is NumberFormatException {
                let shown = try CsvIo.quoted(text)
                throw self.error(o, "invalid float value: " + shown)
            }
        }

        func take(_ o: Option, _ values: JList<String>) throws {
            switch o.dest {
            case "help":
                out.print(Cli.HELP.jReplace("\n", Cli.LINE_SEPARATOR))
                throw Exit(0)
            case "truck":
                let t = JList<Double>(repeating: 0.0, count: 3)
                for k in 0..<3 {
                    t[k] = try number(o, values.get(k))
                }
                args.truck = t
            case "max_weight":
                args.maxWeight = try number(o, values.get(0))
            case "mode":
                let v = values.get(0)
                if !Models.MODES.contains(v) {
                    let choices = JList<String>()
                    for m in Models.MODES {
                        let shown = try CsvIo.quoted(m)
                        choices.add(shown)
                    }
                    let given = try CsvIo.quoted(v)
                    throw error(o, "invalid choice: " + given + " (choose from "
                            + jJoin(", ", choices) + ")")
                }
                args.mode = v
            case "geometric":
                args.geometric = true
            case "time":
                args.time = try number(o, values.get(0))
            case "out":
                args.out = values.get(0)
            default:
                throw IllegalStateException(o.dest)
            }
        }

        private static func expected(_ o: Option) -> String {
            return o.nargs == 1 ? "expected one argument" : "expected " + String(o.nargs) + " arguments"
        }

        /** Handles the option at `start` and its values; returns where to go on. */
        func optional(_ start: Int) throws -> Int {
            let f = found[start]!
            if f.option == nil {
                extras.add(argv[start])
                return start + 1
            }
            var o: Option = f.option!
            var written = f.written
            var explicit: String? = f.explicit
            let before = JList<Option>()
            // PORT: both are set in the loop before it is left
            var stop = 0
            var values = JList<String>()
            while true {
                if explicit != nil {
                    if o.nargs == 0 && written.jCharAt(1) != 45 && !explicit!.isEmpty {      // '-'
                        // a one-letter option without a value: the rest may be more one-letter options
                        before.add(o)
                        written = "-" + jChar(explicit!.jCharAt(0))
                        let rest: String? = explicit!.jLength() > 1 ? explicit!.jSubstring(1) : nil
                        if Cli.BY_NAME.containsKey(written) {
                            o = Cli.BY_NAME.get(written)!
                            explicit = rest
                        } else {
                            let shown = try CsvIo.quoted(explicit!)
                            throw error(o, "ignored explicit argument " + shown)
                        }
                    } else if o.nargs == 1 {
                        stop = start + 1
                        values = JList<String>.of(explicit!)
                        break
                    } else if o.nargs > 1 {
                        throw error(o, Parser.expected(o))
                    } else {
                        let shown = try CsvIo.quoted(explicit!)
                        throw error(o, "ignored explicit argument " + shown)
                    }
                } else {
                    let from = start + 1
                    for k in 0..<o.nargs {
                        if from + k >= argv.length || kinds[from + k] != 65 {        // 'A'
                            throw error(o, Parser.expected(o))
                        }
                    }
                    stop = from + o.nargs
                    values = argv.subList(from, stop)
                    break
                }
            }
            for earlier in before {
                try take(earlier, JList<String>())
            }
            try take(o, values)
            return stop
        }

        func parse() throws -> Args {
            var valuesOnly = false
            var lastOption = -1
            for i in 0..<argv.length {
                if valuesOnly {
                    kinds[i] = 65                                // 'A'
                } else if argv[i] == "--" {
                    kinds[i] = 45                                // '-'
                    valuesOnly = true
                } else {
                    found[i] = try asOption(argv[i])
                    kinds[i] = found[i] == nil ? 65 : 79         // 'A' : 'O'
                    if found[i] != nil {
                        lastOption = i
                    }
                }
            }
            var start = 0
            while start <= lastOption {
                var nextOption = start
                while kinds[nextOption] != 79 {                  // 'O'
                    nextOption += 1
                }
                let end = positional(start)
                if end > start {
                    start = end
                    continue
                }
                if kinds[start] != 79 {
                    extras.addAll(argv.subList(start, nextOption))
                    start = nextOption
                }
                start = try optional(start)
            }
            let stop = positional(start)
            extras.addAll(argv.subList(stop, argv.length))
            if positionalLeft {
                throw error("the following arguments are required: items_csv")
            }
            if !extras.isEmpty() {
                throw error("unrecognized arguments: " + jJoin(" ", extras))
            }
            return args
        }
    }

    /** The number an argument spells; white space around it does not count. */
    private static func toFloat(_ text: String) throws -> Double {
        let u = Array(text.utf16)
        var ascii = true
        for i in 0..<u.count {
            if u[i] >= 0x80 {
                ascii = false
                break
            }
        }
        let s: String
        if ascii {
            var a = 0
            var b = u.count
            while a < b && (u[a] == 32 || (u[a] >= 0x09 && u[a] <= 0x0D)) {
                a += 1
            }
            while b > a && (u[b - 1] == 32 || (u[b - 1] >= 0x09 && u[b - 1] <= 0x0D)) {
                b -= 1
            }
            s = text.jSubstring(a, b)
        } else {
            s = try CsvIo.strip(text)
        }
        return try CsvIo.toFloat(s)
    }

    /** Runs the command and returns its exit code. Output goes to `out`, usage errors to `err`. */
    public static func run(_ argv: JList<String>, _ out: PrintStream, _ err: PrintStream) throws -> Int {
        let a: Args
        do {
            a = try Parser(argv, out, err).parse()
        } catch let e as Exit {
            return e.code
        }

        let truck = Truck(a.truck[0], a.truck[1], a.truck[2])
        if a.maxWeight != nil && a.maxWeight! != 0.0 {
            truck.maxWeight = a.maxWeight!
        }
        let items: JList<ItemType>
        do {
            items = try CsvIo.readItemsCsv(a.itemsCsv!)
        } catch let e as CsvIo.CsvError {
            for error in try Py.maps(e.errors) {
                var `where` = ""
                if Py.truthy(error.get("row")) {
                    `where` = "row " + Py.str(error.get("row")) + ": "
                }
                let field: String = jStr(error.get("field"))
                let message: String = jStr(error.get("message"))
                out.println(a.itemsCsv! + ": " + `where` + field + " " + message)
            }
            return 2
        }
        let opts: PackOptions = try a.geometric ? PackOptions.legacy() : PackOptions()
        opts.mode = a.mode
        opts.timeLimit = a.time
        let run: Optimization = try Optimizer.optimize(truck, items, opts)
        let res: PackResult = run.best
        for p in res.placements {
            let instruction: String = try Instructions.describe(p, truck)
            out.println("Step " + String(p.step) + ": " + instruction.jReplace("\n", " "))
        }
        out.println()
        var loaded: String = "Loaded " + String(res.placements.size()) + " boxes, "
        loaded += Py.fixed(res.volumeUtilization() * 100.0, 1) + "% of volume, strategy: " + res.strategy
        out.println(loaded)
        for left in res.unplaced {
            out.println("Not loaded: " + String(left.count) + " x " + left.item.name + " (" + left.item.itemId + ")")
        }
        let v: PyDict = res.validation
        var check: String = "Plan check: " + (Py.truthy(v.get("ok")) ? "passed" : "FAILED")
        check += " (" + String(run.variantsRun) + " variants in " + Py.fixed(run.elapsed, 2) + " s)"
        out.println(check)
        for note in run.notes {
            out.println("Note: " + note)
        }
        if a.out != nil && !a.out!.isEmpty {
            try CsvIo.writePlanCsv(res, a.out!)
        }
        return 0
    }

    // PORT: in Java an error that nothing catches ends the program with exit code 1 and names the
    // error on the error output; here it is thrown on to the one who called `main`.
    public static func main(_ args: JList<String>) throws {
        let code = try run(args, PrintStream.out, PrintStream.err)
        PrintStream.out.flush()
        exit(Int32(code))
    }
}
