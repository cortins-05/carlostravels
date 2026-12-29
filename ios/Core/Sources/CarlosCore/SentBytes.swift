/// Lets an upload say where the mailbox got to, without knowing who is listening.
public enum SentBytes {
    @TaskLocal public static var at: (@Sendable (Int64) -> Void)?
}
