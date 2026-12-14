package com.pocketlinux.desktop

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/** Minimal embedded RFB client: raw framebuffer updates, no-auth localhost VNC. */
class VncCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val running = AtomicBoolean(false)
    private val writeLock = Any()
    @Volatile private var socket: Socket? = null
    @Volatile private var output: DataOutputStream? = null
    @Volatile private var frame: Bitmap? = null
    @Volatile private var remoteWidth = 800
    @Volatile private var remoteHeight = 600
    @Volatile var onConnectionState: ((Boolean, String) -> Unit)? = null

    fun connect(port: Int = 5900) {
        if (!running.compareAndSet(false, true)) return
        Thread({
            try {
                val connection = Socket()
                connection.tcpNoDelay = true
                connection.connect(InetSocketAddress("127.0.0.1", port), 8000)
                socket = connection
                val input = DataInputStream(BufferedInputStream(connection.getInputStream()))
                val out = DataOutputStream(BufferedOutputStream(connection.getOutputStream()))
                output = out
                handshake(input, out)
                post { onConnectionState?.invoke(true, "Desktop connected") }
                while (running.get() && !connection.isClosed) {
                    readServerMessage(input, out)
                }
            } catch (error: Exception) {
                if (running.get()) post {
                    onConnectionState?.invoke(false, error.message ?: "Desktop connection lost")
                }
            } finally {
                running.set(false)
                try { socket?.close() } catch (_: Exception) {}
                socket = null
                output = null
            }
        }, "PocketLinux-VNC").start()
    }

    private fun handshake(input: DataInputStream, out: DataOutputStream) {
        val version = ByteArray(12)
        input.readFully(version)
        out.write("RFB 003.008\n".toByteArray(Charsets.US_ASCII))
        out.flush()

        val securityCount = input.readUnsignedByte()
        if (securityCount == 0) throw IOException("VNC server rejected the connection")
        val securityTypes = ByteArray(securityCount)
        input.readFully(securityTypes)
        if (!securityTypes.contains(1.toByte())) {
            throw IOException("VNC server requires an unsupported authentication method")
        }
        out.writeByte(1)
        out.flush()
        val securityResult = input.readInt()
        if (securityResult != 0) throw IOException("VNC authentication failed")
        out.writeByte(1) // shared session
        out.flush()

        remoteWidth = input.readUnsignedShort()
        remoteHeight = input.readUnsignedShort()
        val serverPixelFormat = ByteArray(16)
        input.readFully(serverPixelFormat)
        val nameLength = input.readInt()
        if (nameLength !in 0..4096) throw IOException("Invalid VNC desktop name")
        val name = ByteArray(nameLength)
        input.readFully(name)

        // 32-bit little-endian true-colour pixels, RGB shifts 16/8/0.
        val pixelFormat = byteArrayOf(
            32, 24, 0, 1,
            0, -1, 0, -1, 0, -1,
            16, 8, 0, 0, 0, 0
        )
        synchronized(writeLock) {
            out.writeByte(0); out.writeByte(0); out.writeShort(0)
            out.write(pixelFormat)
            out.writeByte(2); out.writeByte(0); out.writeShort(1); out.writeInt(0)
            out.flush()
        }
        frame = Bitmap.createBitmap(remoteWidth, remoteHeight, Bitmap.Config.ARGB_8888)
        requestFrame(out, false)
    }

    private fun readServerMessage(input: DataInputStream, out: DataOutputStream) {
        when (input.readUnsignedByte()) {
            0 -> {
                input.readUnsignedByte()
                val rectangles = input.readUnsignedShort()
                repeat(rectangles) {
                    val x = input.readUnsignedShort()
                    val y = input.readUnsignedShort()
                    val width = input.readUnsignedShort()
                    val height = input.readUnsignedShort()
                    val encoding = input.readInt()
                    when (encoding) {
                        0 -> readRawRectangle(input, x, y, width, height)
                        -223 -> {
                            remoteWidth = width
                            remoteHeight = height
                            frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        }
                        else -> throw IOException("Unsupported VNC framebuffer encoding: $encoding")
                    }
                }
                postInvalidate()
                requestFrame(out, true)
            }
            2 -> { /* Bell */ }
            3 -> {
                val length = input.readInt()
                if (length !in 0..1_048_576) throw IOException("Invalid VNC server message")
                val data = ByteArray(length)
                input.readFully(data)
            }
            else -> throw IOException("Unknown VNC server message")
        }
    }

    private fun readRawRectangle(
        input: DataInputStream,
        x: Int,
        y: Int,
        width: Int,
        height: Int
    ) {
        if (width <= 0 || height <= 0 || width.toLong() * height > 2_000_000L) {
            throw IOException("Invalid framebuffer rectangle")
        }
        val bytes = ByteArray(width * height * 4)
        input.readFully(bytes)
        val pixels = IntArray(width * height)
        var offset = 0
        for (index in pixels.indices) {
            val b = bytes[offset].toInt() and 0xff
            val g = bytes[offset + 1].toInt() and 0xff
            val r = bytes[offset + 2].toInt() and 0xff
            val a = bytes[offset + 3].toInt() and 0xff
            pixels[index] = (if (a == 0) 0xff else a shl 24) or (r shl 16) or (g shl 8) or b
            offset += 4
        }
        synchronized(this) {
            frame?.setPixels(pixels, 0, width, x, y, width, height)
        }
    }

    private fun requestFrame(out: DataOutputStream, incremental: Boolean) {
        synchronized(writeLock) {
            out.writeByte(3)
            out.writeByte(if (incremental) 1 else 0)
            out.writeShort(0); out.writeShort(0)
            out.writeShort(remoteWidth); out.writeShort(remoteHeight)
            out.flush()
        }
    }

    fun movePointer(dxNormalized: Float, dyNormalized: Float) {
        val current = pointerPosition
        val x = (current.first + dxNormalized * remoteWidth).toInt().coerceIn(0, remoteWidth - 1)
        val y = (current.second + dyNormalized * remoteHeight).toInt().coerceIn(0, remoteHeight - 1)
        pointerPosition = x to y
        sendPointer(x, y, pointerMask)
    }

    @Volatile private var pointerPosition: Pair<Int, Int> = 400 to 300
    @Volatile private var pointerMask: Int = 0

    fun click(button: Int, pressed: Boolean) {
        val bit = when (button) { 1 -> 1; 2 -> 2; else -> 4 }
        pointerMask = if (pressed) pointerMask or bit else pointerMask and bit.inv()
        sendPointer(pointerPosition.first, pointerPosition.second, pointerMask)
    }

    fun sendKey(keysym: Int, pressed: Boolean) {
        synchronized(writeLock) {
            try {
                val out = output ?: return
                out.writeByte(4)
                out.writeByte(if (pressed) 1 else 0)
                out.writeShort(0)
                out.writeInt(keysym)
                out.flush()
            } catch (_: Exception) {}
        }
    }

    private fun sendPointer(x: Int, y: Int, mask: Int) {
        synchronized(writeLock) {
            try {
                val out = output ?: return
                out.writeByte(5); out.writeByte(mask)
                out.writeShort(x); out.writeShort(y); out.flush()
            } catch (_: Exception) {}
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(0xff080b12.toInt())
        val bitmap = frame ?: return
        val scale = minOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
        val drawWidth = bitmap.width * scale
        val drawHeight = bitmap.height * scale
        val left = (width - drawWidth) / 2f
        val top = (height - drawHeight) / 2f
        canvas.drawBitmap(bitmap, null, android.graphics.RectF(left, top, left + drawWidth, top + drawHeight), paint)
    }

    fun disconnect() {
        running.set(false)
        try { socket?.close() } catch (_: Exception) {}
        socket = null
        output = null
    }
}
