package com.subtitlemaker.app.gif

import java.io.OutputStream

/**
 * 움직이는 GIF(GIF89a)를 [out]에 쓴다. 장마다 그 장에 맞는 색 256개를 골라 화질을 지킨다.
 * [addFrame]을 장 수만큼 부른 뒤 [finish]를 부른다([out]은 닫지 않는다).
 *
 * [loop]: 되풀이 횟수, 0이면 끝없이. [dither]: 색을 줄여 생기는 띠를 점 무늬로 풀어 부드럽게(파일은 조금 커진다).
 * [maxColors]: 한 장에 쓸 색 수(2~256).
 */
class GifEncoder(
    private val out: OutputStream,
    val width: Int,
    val height: Int,
    loop: Int = 0,
    private val dither: Boolean = true,
    private val maxColors: Int = 256,
) {
    private val indices: ByteArray
    private var finished = false

    init {
        require(width in 1..0xFFFF && height in 1..0xFFFF) { "GIF 크기는 1~65535여야 해요: ${width}x$height" }
        require(maxColors in 2..256) { "색 수는 2~256이어야 해요: $maxColors" }
        indices = ByteArray(width * height)
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        // 화면 크기. 전체 색 표는 두지 않고 장마다 색 표를 둔다.
        short(width)
        short(height)
        out.write(0x70)
        out.write(0)
        out.write(0)
        // 되풀이 횟수(NETSCAPE2.0 확장).
        out.write(0x21)
        out.write(0xFF)
        out.write(11)
        out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        out.write(3)
        out.write(1)
        short(loop.coerceIn(0, 0xFFFF))
        out.write(0)
    }

    /** 한 장을 더한다. [argb]: 왼쪽 위부터 가로로 [width]×[height]개(알파는 무시). [delayCs]: 보여 줄 시간(1/100초). */
    fun addFrame(argb: IntArray, delayCs: Int) {
        require(argb.size == width * height) { "픽셀 수가 달라요: ${argb.size} != ${width}x$height" }
        check(!finished) { "이미 끝낸 GIF예요." }
        val palette = ColorQuantizer.palette(argb, maxColors)
        palette.map(argb, width, indices, dither)

        // 이 장을 보여 줄 시간. 다음 장이 그대로 덮어쓴다.
        out.write(0x21)
        out.write(0xF9)
        out.write(4)
        out.write(0x04)
        short(delayCs.coerceIn(0, 0xFFFF))
        out.write(0)
        out.write(0)

        // 그림 자리(전체)와 이 장의 색 표.
        out.write(0x2C)
        short(0)
        short(0)
        short(width)
        short(height)
        out.write(0x80 or (palette.bits - 1))
        val table = ByteArray((1 shl palette.bits) * 3)
        palette.colors.forEachIndexed { i, c ->
            table[i * 3] = (c shr 16).toByte()
            table[i * 3 + 1] = (c shr 8).toByte()
            table[i * 3 + 2] = c.toByte()
        }
        out.write(table)

        LzwWriter(out, maxOf(2, palette.bits)).write(indices)
    }

    /** 파일을 끝맺는다. */
    fun finish() {
        if (finished) return
        finished = true
        out.write(0x3B)
        out.flush()
    }

    private fun short(v: Int) {
        out.write(v and 0xFF)
        out.write((v shr 8) and 0xFF)
    }
}

/**
 * GIF의 LZW 압축: 이미 나온 색 번호 줄을 사전에 올려 짧은 부호로 바꾼다. 부호 길이는 사전이 커지는 만큼 늘고,
 * 사전(4096개)이 가득 차면 비우고 다시 시작한다. 부호는 255바이트 이하 묶음으로 나눠 쓴다.
 */
private class LzwWriter(private val out: OutputStream, private val minCodeSize: Int) {
    private val hashKey = IntArray(HASH_SIZE)
    private val hashCode = IntArray(HASH_SIZE)
    private val block = ByteArray(255)
    private var blockSize = 0
    private var bitBuffer = 0
    private var bitCount = 0
    private var codeBits = 0
    private var maxCode = 0
    private var nextCode = 0
    private var clearPending = false

    fun write(indices: ByteArray) {
        out.write(minCodeSize)
        val clearCode = 1 shl minCodeSize
        val endCode = clearCode + 1
        val startBits = minCodeSize + 1
        codeBits = startBits
        maxCode = (1 shl codeBits) - 1
        nextCode = clearCode + 2
        clearPending = false
        hashKey.fill(-1)
        emit(clearCode, startBits)

        var prefix = indices[0].toInt() and 0xFF
        for (p in 1 until indices.size) {
            val pixel = indices[p].toInt() and 0xFF
            val key = (pixel shl MAX_BITS) + prefix
            var i = (pixel shl HASH_SHIFT) xor prefix
            var found = false
            if (hashKey[i] == key) {
                found = true
            } else if (hashKey[i] >= 0) {
                val step = if (i == 0) 1 else HASH_SIZE - i
                while (true) {
                    i -= step
                    if (i < 0) i += HASH_SIZE
                    if (hashKey[i] == key) {
                        found = true
                        break
                    }
                    if (hashKey[i] < 0) break
                }
            }
            if (found) {
                prefix = hashCode[i]
                continue
            }
            emit(prefix, startBits)
            prefix = pixel
            if (nextCode < MAX_CODES) {
                hashCode[i] = nextCode++
                hashKey[i] = key
            } else {
                // 사전이 가득 찼다: 비우고 처음 길이로 돌아간다.
                hashKey.fill(-1)
                nextCode = clearCode + 2
                clearPending = true
                emit(clearCode, startBits)
            }
        }
        emit(prefix, startBits)
        emit(endCode, startBits)
        while (bitCount > 0) {
            byte(bitBuffer and 0xFF)
            bitBuffer = bitBuffer ushr 8
            bitCount -= 8
        }
        bitBuffer = 0
        bitCount = 0
        flushBlock()
        out.write(0)
    }

    private fun emit(code: Int, startBits: Int) {
        bitBuffer = bitBuffer or (code shl bitCount)
        bitCount += codeBits
        while (bitCount >= 8) {
            byte(bitBuffer and 0xFF)
            bitBuffer = bitBuffer ushr 8
            bitCount -= 8
        }
        // 다음 부호부터 쓸 길이: 사전이 지금 길이로 셀 수 있는 수를 넘으면 한 비트 늘린다.
        if (clearPending) {
            codeBits = startBits
            maxCode = (1 shl codeBits) - 1
            clearPending = false
        } else if (nextCode > maxCode && codeBits < MAX_BITS) {
            codeBits++
            maxCode = if (codeBits == MAX_BITS) MAX_CODES else (1 shl codeBits) - 1
        }
    }

    private fun byte(b: Int) {
        block[blockSize++] = b.toByte()
        if (blockSize == block.size) flushBlock()
    }

    private fun flushBlock() {
        if (blockSize == 0) return
        out.write(blockSize)
        out.write(block, 0, blockSize)
        blockSize = 0
    }

    private companion object {
        const val MAX_BITS = 12
        const val MAX_CODES = 1 shl MAX_BITS
        const val HASH_SIZE = 5003

        /** 해시 자리: (색 번호 << 4) xor 앞 부호. 5003칸에 맞춘 값. */
        const val HASH_SHIFT = 4
    }
}
