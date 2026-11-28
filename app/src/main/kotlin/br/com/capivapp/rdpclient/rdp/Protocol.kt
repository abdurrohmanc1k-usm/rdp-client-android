package br.com.capivapp.rdpclient.rdp

/** Mouse flags of the RDP input PDUs (MS-RDPBCGR 2.2.8.1.1.3.1.1.3). */
object MouseFlags {
    const val HWHEEL = 0x0400
    const val WHEEL = 0x0200
    const val WHEEL_NEGATIVE = 0x0100
    const val MOVE = 0x0800
    const val DOWN = 0x8000
    const val BUTTON1 = 0x1000
    const val BUTTON2 = 0x2000
    const val BUTTON3 = 0x4000
    const val XDOWN = 0x8000
    const val XBUTTON1 = 0x0001
    const val XBUTTON2 = 0x0002

    /** One wheel notch in RDP units. */
    const val WHEEL_STEP = 120

    /** Wheel flags for a rotation of `delta` units (positive scrolls up or right). */
    fun wheel(base: Int, delta: Int): Int {
        val amount = delta.coerceIn(-255, 255)
        if (amount >= 0) return base or amount
        return base or WHEEL_NEGATIVE or ((0x100 + amount) and 0xFF)
    }
}

/** FreeRDP's touch flags (freerdp/client.h). */
object TouchFlags {
    const val DOWN = 0x01
    const val UP = 0x02
    const val MOTION = 0x04
    const val CANCEL = 0x08
}

/** Keyboard toggle states for the synchronize event. */
object SyncFlags {
    const val SCROLL_LOCK = 0x01
    const val NUM_LOCK = 0x02
    const val CAPS_LOCK = 0x04
}

/** FreeRDP's reasons for asking credentials (rdp_auth_reason). */
object AuthReason {
    const val NLA = 0
    const val TLS = 1
    const val RDP = 2
    const val GATEWAY_HTTP = 3
    const val GATEWAY_RDG = 4
    const val GATEWAY_RPC = 5

    fun isGateway(reason: Int) = reason in GATEWAY_HTTP..GATEWAY_RPC
}

/** Flags FreeRDP passes with a certificate to check. */
object CertFlags {
    const val GATEWAY = 0x20
    const val CHANGED = 0x40
    const val MISMATCH = 0x80
}

/** Answers to a certificate check. */
object CertAnswer {
    const val REJECT = 0
    const val TRUST_ALWAYS = 1
    const val TRUST_ONCE = 2
}

/** The few NTSTATUS codes the redirected drives answer with. */
object NtStatus {
    const val SUCCESS = 0x00000000
    const val NO_MORE_FILES = 0x80000006.toInt()
    const val UNSUCCESSFUL = 0xC0000001.toInt()
    const val NOT_SUPPORTED = 0xC00000BB.toInt()
    const val NO_SUCH_FILE = 0xC000000F.toInt()
    const val ACCESS_DENIED = 0xC0000022.toInt()
    const val OBJECT_NAME_NOT_FOUND = 0xC0000034.toInt()
    const val OBJECT_NAME_COLLISION = 0xC0000035.toInt()
    const val OBJECT_PATH_NOT_FOUND = 0xC000003A.toInt()
    const val FILE_IS_A_DIRECTORY = 0xC00000BA.toInt()
    const val NOT_A_DIRECTORY = 0xC0000103.toInt()
    const val DIRECTORY_NOT_EMPTY = 0xC0000101.toInt()
    const val MEDIA_WRITE_PROTECTED = 0xC00000A2.toInt()
}

/** CreateDisposition and CreateOptions of a create request (MS-SMB2 2.2.13). */
object CreateRequest {
    const val SUPERSEDE = 0
    const val OPEN = 1
    const val CREATE = 2
    const val OPEN_IF = 3
    const val OVERWRITE = 4
    const val OVERWRITE_IF = 5

    const val DIRECTORY_FILE = 0x00000001
    const val NON_DIRECTORY_FILE = 0x00000040
    const val DELETE_ON_CLOSE = 0x00001000

    /** Information values of the create response. */
    const val SUPERSEDED = 0
    const val OPENED = 1
    const val CREATED = 2
    const val OVERWRITTEN = 3
}

/** FreeRDP last-error codes the app tells apart (freerdp/error.h: class << 16 | code). */
object RdpErrors {
    private fun info(code: Int) = (1 shl 16) or code
    private fun connect(code: Int) = (2 shl 16) or code

    val DISCONNECTED_BY_SERVER = info(0x01)
    val LOGGED_OFF_BY_SERVER = info(0x02)
    val IDLE_TIMEOUT = info(0x03)
    val LOGON_TIMEOUT = info(0x04)
    val REPLACED_BY_OTHER = info(0x05)
    val LOGOFF_BY_USER = info(0x0C)

    val DNS_ERROR = connect(0x04)
    val DNS_NAME_NOT_FOUND = connect(0x05)
    val CONNECT_FAILED = connect(0x06)
    val TLS_CONNECT_FAILED = connect(0x08)
    val AUTHENTICATION_FAILED = connect(0x09)
    val INSUFFICIENT_PRIVILEGES = connect(0x0A)
    val CANCELLED = connect(0x0B)
    val SECURITY_NEGOTIATION_FAILED = connect(0x0C)
    val TRANSPORT_FAILED = connect(0x0D)
    val PASSWORD_EXPIRED = connect(0x0E)
    val ACCOUNT_DISABLED = connect(0x12)
    val PASSWORD_MUST_CHANGE = connect(0x13)
    val LOGON_FAILURE = connect(0x14)
    val WRONG_PASSWORD = connect(0x15)
    val ACCESS_DENIED = connect(0x16)
    val ACCOUNT_RESTRICTION = connect(0x17)
    val ACCOUNT_LOCKED_OUT = connect(0x18)
    val ACCOUNT_EXPIRED = connect(0x19)
    val NO_CREDENTIALS = connect(0x1B)
    val HYBRID_REQUIRED = connect(0x1E)

    /** Ours (PONTE_ERROR_ENDED_AFTER_LOGIN): the server closed the session right after it opened. */
    val ENDED_AFTER_LOGIN = (0x50 shl 16) or 0x01

    /** The user (or this app) ended the session: nothing to report. */
    fun isUserEnded(code: Int) = code == 0 || code == CANCELLED || code == LOGOFF_BY_USER
}
