import Foundation

/** A file the user chose or dropped on the window: its name and where its bytes come from. */
public final class FileRef {
    public let name: String
    public let path: String?
    public let bytes: [UInt8]?

    public init(_ name: String, _ path: String?, _ bytes: [UInt8]?) {
        self.name = name
        self.path = path
        self.bytes = bytes
    }

    public static func of(_ path: String) -> FileRef {
        return FileRef(URL(fileURLWithPath: path).lastPathComponent, path, nil)
    }

    /** A file that exists in memory only. */
    public static func of(_ name: String, _ bytes: [UInt8]) -> FileRef {
        return FileRef(name, nil, bytes)
    }

    /** The content of the file. Reads the disk: not for the interface thread. */
    public func read() throws -> [UInt8] {
        if let given = bytes {
            return given
        }
        return try jReadBytes(jNeed(path))
    }
}
