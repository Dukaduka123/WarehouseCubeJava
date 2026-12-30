import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * The command line against reference results (parity/make_engine_rest_golden.py): what it prints,
 * its exit code and the files it writes, for runs that plan a load, runs with freight lists that
 * cannot be used, and arguments that are refused.
 *
 * Each run is started in a folder that holds the freight lists, as the reference runs were. The
 * only thing not compared is the number of seconds in "N variants in S s"; the number of variants
 * is, and the freight lists are small enough for every search to finish far inside the default
 * limit of ten seconds.
 *
 * PORT: in Java each run is a program of its own (a second Java process). A test here cannot
 * start one, so every run goes through `Cli.run` inside this program, with the folder of the
 * freight lists as the working directory while it runs. See `run` for what that changes.
 */
final class CliReferenceTest: XCTestCase {

    private static let ELAPSED = JPattern.compile("variants in \\d+\\.\\d\\d s\\)")

    private static let FILES: JMap<String, String> = {
        let f = JMap<String, String>()
        f.put("ok.csv", "id,name,length,width,height,quantity\nA,Box,60,40,40,3\n")
        f.put("mixed.csv", "id,name,length,width,height,weight,quantity,rotation,type,stop\n"
                + "PAL,Pallet,120,100,110,320,4,upright,pallet,2\nBOX,\"Box, large\",60,40,40,12,40,,,1\n"
                + "TUBE,Tube,280,15,15,18,6,,,\nHUGE,Too big,900,300,300,5,2,,,\nDRUM,Drum,60,60,90,150,5,fixed,irregular,\n")
        f.put("bad.csv", "id,length,width,height,quantity\nA,x,2,3,1.5\nB,1,2,,\n")
        f.put("nocols.csv", "id,name\nA,B\n")
        f.put("semi.csv", "id;length;width;height;weight\nA;60,5;40;40;12,5\nB;30;30;30;3\n")
        f.put("bom.csv", "\u{feff}id,name,length,width,height,quantity\nA,Caf\u{00e9},60,40,40,2\n")
        f.put("zero.csv", "id,length,width,height\nA,0,2,3\n")
        f.put("empty.csv", "")
        return f
    }()

    // PORT: helper. JUnit's `@TempDir`: a new, empty folder for one test.
    private static func tempDir() throws -> String {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("warehousecube-cli-" + jRandomHex())
        do {
            try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        } catch {
            throw UncheckedIOException(url.path, error)
        }
        return url.path
    }

    // PORT: helper. JUnit removes the folder of `@TempDir` after the test.
    private static func removeDir(_ path: String) {
        try? FileManager.default.removeItem(atPath: path)
    }

    // PORT: helper. Java's `Files.list(dir)`: the names of what is in a folder.
    private static func namesIn(_ dir: String) throws -> [String] {
        do {
            return try FileManager.default.contentsOfDirectory(atPath: dir)
        } catch {
            throw UncheckedIOException(dir, error)
        }
    }

    // PORT: helper. Java's `Files.delete(path)`.
    private static func delete(_ path: String) throws {
        do {
            try FileManager.default.removeItem(atPath: path)
        } catch {
            throw UncheckedIOException(path, error)
        }
    }

    /** Runs the command line in `dir`. */
    private static func run(_ dir: String, _ argv: JList<String>, _ expected: PyDict) throws -> PyDict {
        for f in FILES.entrySet() {
            try jWriteBytes(dir + "/" + f.key, jUtf8(f.value))
        }
        // PORT: the Java starts a second Java process in `dir` and reads what it wrote to its
        // standard output and error from two files. Here the command runs inside this program:
        // the working directory is `dir` while it runs, and its output is collected as text.
        let before = FileManager.default.currentDirectoryPath
        if !FileManager.default.changeCurrentDirectoryPath(dir) {
            throw IllegalStateException("cannot work in " + dir)
        }
        defer {
            _ = FileManager.default.changeCurrentDirectoryPath(before)
        }
        let out = StringBuilder()
        let err = StringBuilder()
        var code: Int = 0
        // PORT: a Java program that ends with an error nothing caught names the error on its error
        // output and has the exit code 1; that is the doing of Java's runtime, not of `Cli`. Here
        // `Cli.run` throws the error on, and this test notes what the runtime would have done:
        // exit code 1 and the error named. Only where the reference says the run was "raised";
        // anywhere else the error goes on and the case fails.
        var thrown: JException? = nil
        do {
            code = try Cli.run(argv, PrintStream({ s in _ = out.append(s) }), PrintStream({ s in _ = err.append(s) }))
        } catch let e as JException {
            if !expected.containsKey("raised") {
                throw e
            }
            code = 1
            thrown = e
        }
        let stdout: String = out.toString().jReplace("\r\n", "\n")
        var stderr: String = err.toString().jReplace("\r\n", "\n")
        if let e = thrown {
            // PORT: the line with which Java's runtime names the error: its class and its message.
            if type(of: e) == IllegalArgumentException.self {
                stderr += "Exception in thread \"main\" java.lang.IllegalArgumentException: " + jStr(e.getMessage()) + "\n"
            } else if type(of: e) == UncheckedIOException.self {
                stderr += "Exception in thread \"main\" java.io.UncheckedIOException: " + jStr(e.getMessage()) + "\n"
            } else {
                stderr += "Exception in thread \"main\" " + e.description + "\n"
            }
        }
        let got = PyDict()
        let args = PyList()
        for a in argv {
            args.add(a)
        }
        got.put("argv", args)
        got.put("exit", code)
        got.put("stdout", CliReferenceTest.ELAPSED.matcher(stdout).replaceAll("variants in X s)"))
        if expected.containsKey("raised") {
            // the run ended with an error that nothing caught; it is named on the error output
            let raised: String = try Py.s(expected.get("raised"))
            var wanted: String = "an error of a kind this test does not know: " + raised
            if raised.hasPrefix("ValueError: ") {
                wanted = "java.lang.IllegalArgumentException: " + raised.jSubstring("ValueError: ".jLength())
            } else if raised.hasPrefix("FileNotFoundError: ") || raised.hasPrefix("PermissionError: ") {
                wanted = "java.io.UncheckedIOException: "
            }
            got.put("raised", stderr.jContains(wanted) ? raised : stderr)
        } else {
            got.put("stderr", stderr)
        }
        let written = JTreeMap<String, String> { (a: String, b: String) -> Int in
            return jCompare(a, b)
        }
        for name in try namesIn(dir) {
            let path = dir + "/" + name
            if !FILES.containsKey(name) {
                written.put(name, String(decoding: try jReadBytes(path), as: UTF8.self))
            }
            try delete(path)
        }
        let files = PyDict()
        for e in written.entrySet() {
            files.put(e.key, e.value)
        }
        got.put("written", files)
        return got
    }

    func testRunsOfTheCommandLine() throws {
        let tmp = try CliReferenceTest.tempDir()
        defer {
            CliReferenceTest.removeDir(tmp)
        }
        let cases: PyList = try Py.list(Golden.load("engine/cli.json"))
        let wrapped = PyList()
        for o in cases {
            let c = PyDict()
            c.put("argv", try Py.map(o).get("argv"))
            c.put("expected", o)
            wrapped.add(c)
        }
        let n = try RestCases.replay("cli.json", wrapped) { (c: PyDict) throws -> Any? in
            let argv: JList<String> = try RestCases.need(EngineCases.texts(c.get("argv")))
            return try CliReferenceTest.run(tmp, argv, Py.map(c.get("expected")))
        }
        XCTAssertTrue(n >= 60, "cases: " + String(n))
    }

    func testTheSameRunInsideThisProgram() throws {
        let tmp = try CliReferenceTest.tempDir()
        defer {
            CliReferenceTest.removeDir(tmp)
        }
        let items = tmp + "/ok.csv"
        try jWriteBytes(items, jUtf8(CliReferenceTest.FILES.get("ok.csv")!))
        let plan = tmp + "/plan.csv"
        let out = StringBuilder()
        let err = StringBuilder()
        let code: Int = try Cli.run(JList<String>.of(items, "--out", plan, "--time", "600"),
                PrintStream({ s in _ = out.append(s) }), PrintStream({ s in _ = err.append(s) }))
        XCTAssertEqual(0, code)
        XCTAssertEqual("", err.toString())
        // PORT: Java replaces `System.lineSeparator()` by "\n"; the Swift command line writes "\n".
        let text: String = out.toString()
        XCTAssertTrue(text.jContains("\n\nLoaded 3 boxes, "), text)
        XCTAssertTrue(text.jContains("Plan check: passed ("), text)
        XCTAssertTrue(!text.jContains("Note: Tried"), text)
        let planBytes: [UInt8] = try jReadBytes(plan)
        XCTAssertTrue(String(decoding: planBytes, as: UTF8.self).hasPrefix("step,item_id,name,unit,"))
        XCTAssertTrue(planBytes.count > 100)

        out.setLength(0)
        let refused: Int = try Cli.run(JList<String>.of("--mode"), PrintStream({ s in _ = out.append(s) }),
                PrintStream({ s in _ = err.append(s) }))
        XCTAssertEqual(2, refused)
        XCTAssertEqual("", out.toString())
        XCTAssertTrue(err.toString().jContains("error: argument --mode: expected one argument"))
    }
}
