package com.cortins.carlostravels.data.sync

import java.io.IOException

/** Why talking to the mailbox failed, in the terms a person can act on. */
enum class Problem(
    /** Trying again later, without anyone doing anything, can work. */
    val temporary: Boolean = false,
) {
    NO_INTERNET(true),
    UNREACHABLE(true),
    BAD_ADDRESS(true),
    BAD_CERTIFICATE(true),
    /** The answer was not the service's: typically a hotel wifi asking to sign in. */
    NOT_OUR_SERVER(true),
    SERVER_ERROR(true),
    RATE_LIMITED(true),
    /** Originals paused because the phone left wifi. */
    WAITING_WIFI(true),
    /** Changes dated in the future are waiting: some phone's clock is wrong. */
    CLOCK(true),
    APP_TOO_OLD,
    BAD_CODE,
    BAD_REQUEST,
    /** The code creates the family on the server, and this phone has none yet. */
    NEEDS_FAMILY,
    FAMILY_EXISTS,
    DEVICE_EXISTS,
    TOO_MANY_DEVICES,
    UNAUTHORIZED,
    SIGN_IN_NEEDED,
    /** The permission is of a Google account that is not the group's. */
    OTHER_ACCOUNT,
    PERMISSION_DENIED,
    API_DISABLED,
    GOOGLE_SETUP,
    GOOGLE_UNAVAILABLE,
    NO_SPACE,
    TOO_LARGE,
    CONFLICT,
    CORRUPT,
    PHONE_FULL,
    UNKNOWN(true),
}

class SyncException(val problem: Problem, cause: Throwable? = null) : IOException(problem.name, cause)

/** The mailbox no longer knows the cursor: read everything and upload everything again. */
class CursorReset : IOException("cursor_reset")
