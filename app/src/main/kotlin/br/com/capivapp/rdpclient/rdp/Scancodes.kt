package br.com.capivapp.rdpclient.rdp

import android.view.KeyEvent

/**
 * RDP sends keys as PC scancodes (set 1, 0x100 marks the E0 prefix), which name a key's place on
 * the keyboard, not its character: the remote computer applies its own layout. A physical
 * keyboard's event carries the Linux key code of the key ([KeyEvent.getScanCode]), which maps to
 * the PC scancode one to one, so every layout works the same. Keys without one (soft keyboards,
 * injected events) fall back to their Android key code.
 */
object Scancodes {
    private const val EXTENDED = 0x100

    const val LEFT_CTRL = 0x1D
    const val LEFT_SHIFT = 0x2A
    const val LEFT_ALT = 0x38
    const val RIGHT_ALT = EXTENDED or 0x38
    const val LEFT_WIN = EXTENDED or 0x5B
    const val DELETE = EXTENDED or 0x53
    const val ESCAPE = 0x01
    const val TAB = 0x0F
    const val ENTER = 0x1C
    const val BACKSPACE = 0x0E
    const val HOME = EXTENDED or 0x47
    const val END = EXTENDED or 0x4F
    const val PAGE_UP = EXTENDED or 0x49
    const val PAGE_DOWN = EXTENDED or 0x51
    const val UP = EXTENDED or 0x48
    const val DOWN = EXTENDED or 0x50
    const val LEFT = EXTENDED or 0x4B
    const val RIGHT = EXTENDED or 0x4D
    const val PRINT_SCREEN = EXTENDED or 0x37
    const val MENU = EXTENDED or 0x5D
    const val F1 = 0x3B
    const val F4 = 0x3E
    const val D = 0x20
    const val E = 0x12
    const val L = 0x26
    const val R = 0x13

    /** F1..F12: F11 and F12 sit after the keypad in set 1. */
    fun function(n: Int): Int = if (n <= 10) F1 + n - 1 else 0x57 + n - 11

    /** Linux evdev codes 1..83 are the set 1 scancodes themselves; past that they part ways. */
    private const val DIRECT_LAST = 83

    private val LINUX_EXTRA: Map<Int, Int> = mapOf(
        86 to 0x56, // KEY_102ND: the extra key of ISO keyboards
        87 to 0x57, // F11
        88 to 0x58, // F12
        89 to 0x73, // KEY_RO: ABNT2 "/?" and Japanese ro
        92 to 0x79, // KEY_HENKAN
        93 to 0x70, // KEY_KATAKANAHIRAGANA
        94 to 0x7B, // KEY_MUHENKAN
        96 to (EXTENDED or 0x1C), // KEY_KPENTER
        97 to (EXTENDED or 0x1D), // KEY_RIGHTCTRL
        98 to (EXTENDED or 0x35), // KEY_KPSLASH
        99 to PRINT_SCREEN, // KEY_SYSRQ
        100 to RIGHT_ALT, // KEY_RIGHTALT (AltGr)
        102 to HOME,
        103 to UP,
        104 to PAGE_UP,
        105 to LEFT,
        106 to RIGHT,
        107 to END,
        108 to DOWN,
        109 to PAGE_DOWN,
        110 to (EXTENDED or 0x52), // KEY_INSERT
        111 to DELETE,
        113 to (EXTENDED or 0x20), // KEY_MUTE
        114 to (EXTENDED or 0x2E), // KEY_VOLUMEDOWN
        115 to (EXTENDED or 0x30), // KEY_VOLUMEUP
        117 to 0x59, // KEY_KPEQUAL
        121 to 0x7E, // KEY_KPCOMMA: ABNT2 keypad "."
        122 to 0x72, // KEY_HANGEUL
        123 to 0x71, // KEY_HANJA
        124 to 0x7D, // KEY_YEN
        125 to LEFT_WIN, // KEY_LEFTMETA
        126 to (EXTENDED or 0x5C), // KEY_RIGHTMETA
        127 to MENU, // KEY_COMPOSE
        140 to (EXTENDED or 0x21), // KEY_CALC
        155 to (EXTENDED or 0x6C), // KEY_MAIL
        158 to (EXTENDED or 0x6A), // KEY_BACK
        159 to (EXTENDED or 0x69), // KEY_FORWARD
        163 to (EXTENDED or 0x19), // KEY_NEXTSONG
        164 to (EXTENDED or 0x22), // KEY_PLAYPAUSE
        165 to (EXTENDED or 0x10), // KEY_PREVIOUSSONG
        166 to (EXTENDED or 0x24), // KEY_STOPCD
        172 to (EXTENDED or 0x32), // KEY_HOMEPAGE
        173 to (EXTENDED or 0x67), // KEY_REFRESH
        217 to (EXTENDED or 0x65), // KEY_SEARCH
    )

    /** Linux codes of keypad 0..9. */
    private val NUMPAD_LINUX = intArrayOf(82, 79, 80, 81, 75, 76, 77, 71, 72, 73)

    /** Android key codes to Linux codes, for events that come without a scan code. */
    private val KEYCODE_TO_LINUX: Map<Int, Int> = buildMap {
        val letters = "QWERTYUIOP" to 16
        val home = "ASDFGHJKL" to 30
        val bottom = "ZXCVBNM" to 44
        for ((row, first) in listOf(letters, home, bottom)) {
            row.forEachIndexed { i, c -> put(KeyEvent.KEYCODE_A + (c - 'A'), first + i) }
        }
        put(KeyEvent.KEYCODE_0, 11)
        for (n in 1..9) put(KeyEvent.KEYCODE_0 + n, 1 + n)
        for (n in 1..10) put(KeyEvent.KEYCODE_F1 + n - 1, 58 + n)
        put(KeyEvent.KEYCODE_F11, 87)
        put(KeyEvent.KEYCODE_F12, 88)
        for (n in 0..9) put(KeyEvent.KEYCODE_NUMPAD_0 + n, NUMPAD_LINUX[n])
        putAll(
            mapOf(
                KeyEvent.KEYCODE_ESCAPE to 1, KeyEvent.KEYCODE_MINUS to 12, KeyEvent.KEYCODE_EQUALS to 13,
                KeyEvent.KEYCODE_DEL to 14, KeyEvent.KEYCODE_TAB to 15, KeyEvent.KEYCODE_LEFT_BRACKET to 26,
                KeyEvent.KEYCODE_RIGHT_BRACKET to 27, KeyEvent.KEYCODE_ENTER to 28, KeyEvent.KEYCODE_CTRL_LEFT to 29,
                KeyEvent.KEYCODE_SEMICOLON to 39, KeyEvent.KEYCODE_APOSTROPHE to 40, KeyEvent.KEYCODE_GRAVE to 41,
                KeyEvent.KEYCODE_SHIFT_LEFT to 42, KeyEvent.KEYCODE_BACKSLASH to 43, KeyEvent.KEYCODE_COMMA to 51,
                KeyEvent.KEYCODE_PERIOD to 52, KeyEvent.KEYCODE_SLASH to 53, KeyEvent.KEYCODE_SHIFT_RIGHT to 54,
                KeyEvent.KEYCODE_NUMPAD_MULTIPLY to 55, KeyEvent.KEYCODE_ALT_LEFT to 56, KeyEvent.KEYCODE_SPACE to 57,
                KeyEvent.KEYCODE_CAPS_LOCK to 58, KeyEvent.KEYCODE_NUM_LOCK to 69, KeyEvent.KEYCODE_SCROLL_LOCK to 70,
                KeyEvent.KEYCODE_NUMPAD_SUBTRACT to 74, KeyEvent.KEYCODE_NUMPAD_ADD to 78, KeyEvent.KEYCODE_NUMPAD_DOT to 83,
                KeyEvent.KEYCODE_NUMPAD_ENTER to 96, KeyEvent.KEYCODE_CTRL_RIGHT to 97, KeyEvent.KEYCODE_NUMPAD_DIVIDE to 98,
                KeyEvent.KEYCODE_SYSRQ to 99, KeyEvent.KEYCODE_ALT_RIGHT to 100, KeyEvent.KEYCODE_MOVE_HOME to 102,
                KeyEvent.KEYCODE_DPAD_UP to 103, KeyEvent.KEYCODE_PAGE_UP to 104, KeyEvent.KEYCODE_DPAD_LEFT to 105,
                KeyEvent.KEYCODE_DPAD_RIGHT to 106, KeyEvent.KEYCODE_MOVE_END to 107, KeyEvent.KEYCODE_DPAD_DOWN to 108,
                KeyEvent.KEYCODE_PAGE_DOWN to 109, KeyEvent.KEYCODE_INSERT to 110, KeyEvent.KEYCODE_FORWARD_DEL to 111,
                KeyEvent.KEYCODE_VOLUME_MUTE to 113, KeyEvent.KEYCODE_NUMPAD_EQUALS to 117, KeyEvent.KEYCODE_META_LEFT to 125,
                KeyEvent.KEYCODE_META_RIGHT to 126, KeyEvent.KEYCODE_MENU to 127, KeyEvent.KEYCODE_RO to 89,
                KeyEvent.KEYCODE_NUMPAD_COMMA to 121, KeyEvent.KEYCODE_YEN to 124,
            ),
        )
    }


    fun fromLinux(code: Int): Int? = when {
        code in 1..DIRECT_LAST -> code
        else -> LINUX_EXTRA[code]
    }

    /** The scancode for an event, or null when the key has no place on a PC keyboard. */
    fun of(event: KeyEvent): Int? {
        fromLinux(event.scanCode)?.let { return it }
        return KEYCODE_TO_LINUX[event.keyCode]?.let(::fromLinux)
    }

    /** Pause sends its own sequence ([RdpNative.sendPause]). */
    fun isPause(event: KeyEvent) = event.keyCode == KeyEvent.KEYCODE_BREAK || event.scanCode == 119
}
