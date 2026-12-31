import Foundation

/** Taking a picture of the 3D view. The viewer registers how; exports ask for one. */
public enum Capture {
    private static var grab: (() throws -> String?)? = nil

    /** The viewer says how a picture is taken (a PNG as a data URL, or null), or takes its way back with null. */
    public static func registerCapture(_ fn: (() throws -> String?)?) {
        grab = fn
    }

    /** The trailer as a PNG data URL, or null when there is no 3D view. */
    public static func capture() -> String? {
        do {
            return try grab?()
        } catch {
            return nil                       // no search runs on the interface thread: nothing to be stopped
        }
    }

    /** Wait until the window has been drawn `n` more times (state changes reach the 3D view). */
    public static func nextFrames(_ loop: Loop, _ n: Int) -> Promise<Void> {
        let done = Promise<Void>(loop)
        loop.frames(n) {
            loop.later(30) {
                done.resolve(())
            }
        }
        return done
    }

    public static func nextFrames(_ loop: Loop) -> Promise<Void> {
        return nextFrames(loop, 2)
    }
}
