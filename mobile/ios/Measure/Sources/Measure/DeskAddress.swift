import Foundation

/**
 * The address the desktop program shows for phones: `http://<address>:<port>/l/<token>/`.
 * Only such an address is accepted, and only on a local network (10.x, 172.16–31.x, 192.168.x):
 * a code from anywhere else, or a link someone made up, is not an address the app talks to.
 *
 * Java tests the form with the pattern
 * `^http://(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3}):(\d{1,5})/l/([A-Za-z0-9_-]{16,64})/?(?:[?#].*)?$`;
 * here the same form is read by hand, character by character.
 */
public final class DeskAddress: CustomStringConvertible {
    public var host: String
    public let port: Int
    public let token: String

    private init(_ host: String, _ port: Int, _ token: String) {
        self.host = host
        self.port = port
        self.token = token
    }

    /** One to `most` digits from `at` on: their number, and where they end; nil when there is no digit. */
    private static func digits(_ s: [UInt16], _ at: Int, _ end: Int, _ most: Int) -> [Int]? {
        var i: Int = at
        var v = 0
        while i < end && i - at < most && s[i] >= 0x30 && s[i] <= 0x39 {
            v = v * 10 + (Int(s[i]) - 0x30)
            i += 1
        }
        if i == at {
            return nil
        }
        return [v, i]
    }

    private static func isTokenChar(_ c: UInt16) -> Bool {
        if c >= 0x41 && c <= 0x5A {
            return true
        }
        if c >= 0x61 && c <= 0x7A {
            return true
        }
        if c >= 0x30 && c <= 0x39 {
            return true
        }
        return c == 0x5F || c == 0x2D
    }

    /** The address in a text (what a QR code or a link holds); nil when it is none. */
    public static func parse(_ text: String?) -> DeskAddress? {
        guard let given = text else {
            return nil
        }
        let s: [UInt16] = Array(given.utf16)
        // Java's trim(): everything up to the space character is cut off at both ends
        var at: Int = 0
        var end: Int = s.count
        while at < end && s[at] <= 0x20 {
            at += 1
        }
        while end > at && s[end - 1] <= 0x20 {
            end -= 1
        }
        let lead: [UInt16] = Array("http://".utf16)
        if end - at < lead.count {
            return nil
        }
        for i in 0..<lead.count {
            if s[at + i] != lead[i] {
                return nil
            }
        }
        at += lead.count
        var part: [Int] = [0, 0, 0, 0]
        for i in 0..<4 {
            guard let read = digits(s, at, end, 3) else {
                return nil
            }
            part[i] = read[0]
            at = read[1]
            // a point after each of the first three numbers, a colon after the fourth
            let wanted: UInt16 = i < 3 ? 0x2E : 0x3A
            if at >= end || s[at] != wanted {
                return nil
            }
            at += 1
            if part[i] > 255 {
                return nil
            }
        }
        guard let readPort = digits(s, at, end, 5) else {
            return nil
        }
        let port: Int = readPort[0]
        at = readPort[1]
        let path: [UInt16] = Array("/l/".utf16)
        if end - at < path.count {
            return nil
        }
        for i in 0..<path.count {
            if s[at + i] != path[i] {
                return nil
            }
        }
        at += path.count
        let tokenFrom: Int = at
        while at < end && at - tokenFrom < 64 && isTokenChar(s[at]) {
            at += 1
        }
        let tokenTo: Int = at
        if tokenTo - tokenFrom < 16 {
            return nil
        }
        if at < end && s[at] == 0x2F {
            at += 1
        }
        if at < end {
            // only a question or a fragment may follow, on the same line
            if s[at] != 0x3F && s[at] != 0x23 {
                return nil
            }
            var i: Int = at + 1
            while i < end {
                let c: UInt16 = s[i]
                if c == 0x0A || c == 0x0D || c == 0x85 || c == 0x2028 || c == 0x2029 {
                    return nil
                }
                i += 1
            }
        }
        let tenNet: Bool = part[0] == 10
        let homeNet: Bool = part[0] == 192 && part[1] == 168
        let officeNet: Bool = part[0] == 172 && part[1] >= 16 && part[1] <= 31
        let local: Bool = tenNet || homeNet || officeNet
        if !local || port < 1 || port > 65535 {
            return nil
        }
        let host: String = "\(part[0]).\(part[1]).\(part[2]).\(part[3])"
        let token: String = String(decoding: s[tokenFrom..<tokenTo], as: UTF16.self)
        return DeskAddress(host, port, token)
    }

    /** The address with the stroke at its end: requests are named after it. */
    public func base() -> String {
        return "http://\(host):\(port)/l/\(token)/"
    }

    /** For showing: the computer without the token. */
    public func shown() -> String {
        return "\(host):\(port)"
    }

    public func toString() -> String {
        return base()
    }

    public var description: String {
        return base()
    }
}
