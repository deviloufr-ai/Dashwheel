package com.openauto.dash

import java.util.Locale

/*
 * SLCAN, the text protocol of CANable and other USB-CAN adapters on their
 * slcan firmware (Lawicel's CAN232 commands). Each command and each frame is
 * a line ended by CR; the adapter answers a command with CR when it took it,
 * BEL (0x07) when it did not.
 *
 *     t1238DDDDDDDDDDDDDDDD   a frame with an 11-bit id 123, 8 data bytes
 *     T1234567F2DDDD          a 29-bit id
 *     r1230 / R12345678 0     a remote request (no data): skipped
 *
 * A frame may carry 4 hex digits of time stamp after its data. Pure, unit-tested.
 */

/** One frame as heard on the bus: its [id] and up to 8 data [bytes] (0..255). */
data class CanFrame(val id: Int, val extended: Boolean, val bytes: List<Int>) {
    /** "408", or "18DAF110" for a 29-bit id: how the driver types it. */
    val idText: String get() = canIdText(id, extended)

    /** "14 00 3A": the data bytes as hex. */
    val dataText: String get() = bytes.joinToString(" ") { "%02X".format(Locale.US, it) }
}

/** [id] as typed: three digits for an 11-bit id, eight for a 29-bit one. */
fun canIdText(id: Int, extended: Boolean): String =
    if (extended) "%08X".format(Locale.US, id) else "%03X".format(Locale.US, id)

object Slcan {
    const val OK = '\r'
    const val ERROR = '\u0007'

    /** The bit rates slcan knows, in bit/s, by their S command. */
    val BITRATES: Map<Int, Char> = linkedMapOf(
        10_000 to '0', 20_000 to '1', 50_000 to '2', 100_000 to '3', 125_000 to '4',
        250_000 to '5', 500_000 to '6', 800_000 to '7', 1_000_000 to '8'
    )

    /** The ones a car uses: 500k for the engine side of most cars since 2008, 125k and 250k for many body buses, 1M rarely. */
    val CAR_BITRATES = listOf(125_000, 250_000, 500_000, 1_000_000)

    const val DEFAULT_BITRATE = 500_000

    /** "S6\r" for 500 kbit/s; null for a rate slcan has no command for. */
    fun bitrateCommand(bps: Int): String? = BITRATES[bps]?.let { "S$it\r" }

    /** Closes the channel, whatever state the adapter was left in. */
    const val CLOSE = "C\r"

    /** Opens the channel listen-only (Lawicel): the adapter never sends, not even an acknowledgement. */
    const val OPEN_LISTEN = "L\r"

    /** CANable's own way to the same: silent mode, then a plain open. */
    const val SILENT_MODE = "M1\r"
    const val OPEN = "O\r"

    /** Time stamps off, where the firmware has them; a frame's stamp is read past anyway. */
    const val NO_TIMESTAMPS = "Z0\r"

    /** [line] (without its CR) as a frame; null when it is anything else, a remote request or garbled. */
    fun frame(line: String): CanFrame? {
        if (line.isEmpty()) return null
        val extended = when (line[0]) {
            't' -> false
            'T' -> true
            else -> return null
        }
        val idDigits = if (extended) 8 else 3
        if (line.length < 1 + idDigits + 1) return null
        val id = hex(line, 1, idDigits) ?: return null
        if (extended && id > 0x1FFFFFFF || !extended && id > 0x7FF) return null
        val length = line[1 + idDigits].digitToIntOrNull(16)?.takeIf { it <= 8 } ?: return null
        val dataAt = 2 + idDigits
        // The data, then nothing or a 4-digit time stamp.
        val rest = line.length - dataAt - length * 2
        if (rest != 0 && rest != 4) return null
        val bytes = ArrayList<Int>(length)
        for (i in 0 until length) bytes += hex(line, dataAt + i * 2, 2) ?: return null
        if (rest == 4 && hex(line, dataAt + length * 2, 4) == null) return null
        return CanFrame(id, extended, bytes)
    }

    private fun hex(s: String, from: Int, digits: Int): Int? {
        var v = 0
        for (i in from until from + digits) {
            val d = s.getOrNull(i)?.digitToIntOrNull(16) ?: return null
            v = v * 16 + d
        }
        return v
    }
}

/**
 * Lines out of the adapter's bytes, which USB hands over in pieces that don't
 * follow lines: what is left of one waits for the next piece. Each CR ends a
 * line; a BEL is an answer of its own. A line that runs past any frame's
 * length is noise and is dropped.
 *
 * Only an empty CR is an answer that a command was taken: Dashwheel never sends
 * a frame, so a "z" or any other line can only be left over or someone else's,
 * and counted as a yes it once let a residual line take the place of the
 * silent mode's refusal ([SlcanOpener]).
 */
internal class SlcanLineReader {
    private val pending = StringBuilder()

    /**
     * What came in: the frames heard, how many commands were taken ([oks]) or
     * refused ([errors]), the lines that were neither ([others]), and the bytes
     * or over-long lines dropped ([noise]).
     */
    class Read(val frames: List<CanFrame>, val oks: Int, val errors: Int, val others: Int = 0, val noise: Int = 0) {
        /** Nothing but line ends (the LF of a firmware that sends CR LF). */
        val empty: Boolean get() = frames.isEmpty() && oks == 0 && errors == 0 && others == 0 && noise == 0
    }

    /** Part of a line is waiting for the rest. */
    val partial: Boolean get() = pending.isNotEmpty()

    fun reset() = pending.setLength(0)

    fun feed(chunk: ByteArray, length: Int = chunk.size): Read {
        val frames = ArrayList<CanFrame>()
        var oks = 0
        var errors = 0
        var others = 0
        var noise = 0
        for (i in 0 until length) {
            val c = (chunk[i].toInt() and 0xFF).toChar()
            when (c) {
                Slcan.OK, '\n' -> {
                    if (pending.isEmpty()) {
                        if (c == Slcan.OK) oks++
                    } else {
                        Slcan.frame(pending.toString())?.let { frames += it } ?: others++
                        pending.setLength(0)
                    }
                }
                Slcan.ERROR -> {
                    errors++
                    pending.setLength(0)
                }
                else -> {
                    if (c in ' '..'~') pending.append(c) else noise++
                    if (pending.length > MAX_LINE) {
                        pending.setLength(0)
                        noise++
                    }
                }
            }
        }
        return Read(frames, oks, errors, others, noise)
    }

    private companion object {
        // T + 8 id digits + length + 16 data digits + 4 stamp digits.
        const val MAX_LINE = 30
    }
}

/** The adapter's serial port as [SlcanOpener] needs it: a fake one in the tests. */
internal interface SlcanWire {
    fun write(text: String)

    /** Bytes into [buffer], waiting up to [timeoutMs]; 0 when none came. */
    fun read(buffer: ByteArray, timeoutMs: Int): Int

    fun now(): Long
}

/**
 * Sets the bit rate and opens the channel without ever sending: Lawicel's
 * listen-only open, else CANable's silent mode and a plain open.
 *
 * "O" opens a channel that acknowledges every frame on the car's bus unless
 * the silent mode really was set, and nothing read after it can take that
 * back: everything rests on M1's answer. That answer used to be any line that
 * was not a frame, read in the first piece that had one; a frame's tail or a
 * CR left over from a channel left open could then stand for the BEL that
 * refused M1. So now it fails closed: the wire is read until it is silent
 * before, M1 must be answered by one CR and nothing else, then silence, and
 * twice (one stray CR can't answer both, and the real BEL falls in one of the
 * two windows). Anything less and "O" is not sent; the channel is closed.
 */
internal class SlcanOpener(private val wire: SlcanWire, private val lines: SlcanLineReader, private val buffer: ByteArray) {

    /** Null once open; else why not. */
    fun open(bps: Int): UsbCanState? {
        val speed = Slcan.bitrateCommand(bps) ?: return UsbCanState.NOT_SLCAN
        // Closed first: a channel left open answers the speed with an error. Its answer doesn't matter.
        command(Slcan.CLOSE, SlcanLineReader())
        // Then whatever is still on its way (frames of a channel left open, an answer nobody read) is read
        // away until the adapter is silent: taken for the answers below, every one was read a command late
        // and a good adapter said it could not listen only, until it was plugged in again.
        if (!silent(FIRST_SILENCE_MS)) return UsbCanState.NOT_SLCAN
        if (strict(speed) != true) return UsbCanState.NOT_SLCAN
        // Firmware without time stamps refuses it, and its answer is not needed: only the silence after it.
        strict(Slcan.NO_TIMESTAMPS)
        if (!silent(SILENCE_MS)) return UsbCanState.NOT_SLCAN
        // Listen-only by its very command: a wrong yes here opens nothing that could send.
        if (command(Slcan.OPEN_LISTEN, lines) == true) return null
        repeat(2) {
            if (!silent(SILENCE_MS) || strict(Slcan.SILENT_MODE) != true) return closed()
        }
        return if (command(Slcan.OPEN, lines) == true) null else closed()
    }

    private fun closed(): UsbCanState {
        wire.write(Slcan.CLOSE)
        return UsbCanState.NO_LISTEN_ONLY
    }

    /** Reads bytes away until none came for [silenceMs]; false if they kept coming. */
    private fun silent(silenceMs: Long): Boolean {
        val deadline = wire.now() + DRAIN_MAX_MS
        var last = wire.now()
        while (wire.now() < deadline) {
            if (wire.read(buffer, READ_POLL_MS) > 0) last = wire.now()
            else if (wire.now() - last >= silenceMs) {
                lines.reset()
                return true
            }
        }
        return false
    }

    /**
     * A command of a closed channel (S, Z0, M1): true only for one empty CR and
     * nothing else, then [SILENCE_MS] of silence; false for a BEL or anything
     * else heard; null when nothing came.
     */
    private fun strict(text: String): Boolean? {
        wire.write(text)
        val until = wire.now() + ANSWER_MS
        var answeredAt = -1L
        while (true) {
            val now = wire.now()
            if (answeredAt >= 0 && now - answeredAt >= SILENCE_MS) return true
            if (answeredAt < 0 && now >= until) return null
            val n = wire.read(buffer, READ_POLL_MS)
            if (n <= 0) continue
            val read = lines.feed(buffer, n)
            if (read.empty && !lines.partial) continue
            if (answeredAt >= 0 || !read.onlyOneOk || lines.partial) return false
            answeredAt = wire.now()
        }
    }

    private val SlcanLineReader.Read.onlyOneOk: Boolean
        get() = oks == 1 && errors == 0 && others == 0 && noise == 0 && frames.isEmpty()

    /** Sends [text] and waits for its answer: true taken, false refused, null nothing came. */
    private fun command(text: String, reader: SlcanLineReader): Boolean? {
        wire.write(text)
        val until = wire.now() + ANSWER_MS
        while (wire.now() < until) {
            val n = wire.read(buffer, READ_POLL_MS)
            if (n <= 0) continue
            val read = reader.feed(buffer, n)
            if (read.errors > 0) return false
            if (read.oks > 0) return true
        }
        return null
    }

    companion object {
        const val READ_POLL_MS = 200
        const val ANSWER_MS = 600L
        /** Silence asked for before the first command, once the channel is closed. */
        const val FIRST_SILENCE_MS = 500L
        /** Silence asked for after an answer, and before the silent mode. */
        const val SILENCE_MS = 250L
        /** Bytes still coming after this long: not an adapter that can be trusted to listen only. */
        const val DRAIN_MAX_MS = 3_000L
    }
}
