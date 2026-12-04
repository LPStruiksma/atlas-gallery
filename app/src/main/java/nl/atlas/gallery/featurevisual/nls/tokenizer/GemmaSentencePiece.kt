package nl.atlas.gallery.featurevisual.nls.tokenizer

import java.io.File
import java.security.MessageDigest

/**
 * Pure-Kotlin SentencePiece BPE encoder for the pinned Gemma tokenizer model
 * (`big_vision/gemma_tokenizer.model`).
 *
 * Reads the SentencePiece `ModelProto` directly without a protobuf library, verifies the
 * pinned SHA-256 digest and model header settings, stores the 256,000-piece vocabulary in
 * compact primitive arrays, and encodes queries to the SigLIP 2 / NLS-0 text-tower contract:
 * ASCII-only lowercase, no automatic BOS, sticky EOS at the end (or position `length - 1`
 * when truncated), right-padded with PAD to 64 token IDs.
 */
class GemmaSentencePiece private constructor(
    val vocabSize: Int,
    val padId: Int,
    val eosId: Int,
    val bosId: Int,
    val unkId: Int,
    private val pieceBytes: ByteArray,
    private val pieceOffsets: IntArray,
    private val pieceLengths: ShortArray,
    private val pieceScores: FloatArray,
    private val normalTable: IntArray,
    private val normalTableMask: Int,
    private val bytePieceIds: IntArray,
    private val userDefinedTrie: ByteTrieNode,
) {
    /**
     * Encodes [text] to the fixed-length text-tower input contract:
     * ASCII-only lowercase, no BOS, sticky EOS, right-padded with [padId] to [sequenceLength].
     */
    fun encodeForTextTower(
        text: String,
        sequenceLength: Int = DEFAULT_SEQUENCE_LENGTH,
    ): IntArray {
        require(sequenceLength >= 1) {
            "sequenceLength must be >= 1, got $sequenceLength"
        }
        val normalized = asciiLower(text)
        val raw = encodeRaw(normalized)
        val out = IntArray(sequenceLength)
        if (padId != 0) {
            out.fill(padId)
        }
        val contentCount = minOf(raw.size, sequenceLength - 1)
        if (contentCount > 0) {
            System.arraycopy(raw, 0, out, 0, contentCount)
        }
        out[contentCount] = eosId
        return out
    }

    /**
     * Encodes [text] with SentencePiece BPE directly (without ASCII lowercasing, BOS, EOS,
     * truncation, or padding), matching `SentencePieceProcessor.encode(text, out_type=int,
     * add_bos=False, add_eos=False)`.
     */
    fun encodeRaw(text: String): IntArray {
        if (text.isEmpty()) return IntArray(0)
        val normalized = escapeSpacesToMetaspaceUtf8(text)
        if (normalized.isEmpty()) return IntArray(0)

        // Upper bound on initial symbol count is normalized.size (1 byte per symbol).
        val maxSymbols = normalized.size
        val symStart = IntArray(maxSymbols)
        val symLen = IntArray(maxSymbols)
        val symPrev = IntArray(maxSymbols)
        val symNext = IntArray(maxSymbols)
        val symFrozenId = IntArray(maxSymbols)

        var symbolCount = 0
        var pos = 0
        while (pos < normalized.size) {
            val match = userDefinedTrie.longestMatch(normalized, pos)
            val stepLen: Int
            val frozenId: Int
            if (match >= 0L) {
                frozenId = (match ushr 32).toInt()
                stepLen = (match and 0xFFFF_FFFFL).toInt()
            } else {
                frozenId = -1
                stepLen = utf8CodePointLength(normalized, pos)
            }
            symStart[symbolCount] = pos
            symLen[symbolCount] = stepLen
            symPrev[symbolCount] = symbolCount - 1
            symNext[symbolCount] = symbolCount + 1
            symFrozenId[symbolCount] = frozenId
            symbolCount++
            pos += stepLen
        }
        if (symbolCount == 0) return IntArray(0)
        symNext[symbolCount - 1] = -1

        if (symbolCount > 1) {
            val heap = BigramMaxHeap(maxOf(16, symbolCount * 2))

            fun maybeAddPair(left: Int, right: Int) {
                if (left < 0 || right < 0) return
                if (symFrozenId[left] >= 0 || symFrozenId[right] >= 0) return
                val combinedLen = symLen[left] + symLen[right]
                val pieceId = findNormalPieceId(normalized, symStart[left], combinedLen)
                if (pieceId >= 0) {
                    heap.push(left, right, combinedLen, pieceScores[pieceId])
                }
            }

            for (i in 0 until symbolCount - 1) {
                maybeAddPair(i, i + 1)
            }

            while (!heap.isEmpty) {
                val left = heap.peekLeft()
                val right = heap.peekRight()
                val expectedLen = heap.peekSize()
                heap.pop()

                if (symLen[left] == 0 || symLen[right] == 0) continue
                if (symNext[left] != right) continue
                if (symLen[left] + symLen[right] != expectedLen) continue

                symLen[left] = expectedLen
                symLen[right] = 0
                val next = symNext[right]
                symNext[left] = next
                if (next >= 0) {
                    symPrev[next] = left
                }

                maybeAddPair(symPrev[left], left)
                maybeAddPair(left, next)
            }
        }

        // Emit surviving symbols (at most normalized.size tokens even under full byte fallback).
        val out = IntArray(normalized.size)
        var outCount = 0
        var idx = 0
        while (idx >= 0) {
            val frozenId = symFrozenId[idx]
            if (frozenId >= 0) {
                out[outCount++] = frozenId
            } else {
                val start = symStart[idx]
                val len = symLen[idx]
                val pieceId = findNormalPieceId(normalized, start, len)
                if (pieceId >= 0) {
                    out[outCount++] = pieceId
                } else {
                    for (b in start until start + len) {
                        out[outCount++] = bytePieceIds[normalized[b].toInt() and 0xFF]
                    }
                }
            }
            idx = symNext[idx]
        }
        return if (outCount == out.size) out else out.copyOf(outCount)
    }

    private fun findNormalPieceId(buf: ByteArray, start: Int, len: Int): Int {
        var slot = hashBytes(buf, start, len) and normalTableMask
        while (true) {
            val candidateId = normalTable[slot]
            if (candidateId < 0) return -1
            if (pieceLengths[candidateId].toInt() == len &&
                bytesEqual(pieceBytes, pieceOffsets[candidateId], buf, start, len)
            ) {
                return candidateId
            }
            slot = (slot + 1) and normalTableMask
        }
    }

    private class BigramMaxHeap(initialCapacity: Int) {
        private var lefts = IntArray(initialCapacity)
        private var rights = IntArray(initialCapacity)
        private var sizes = IntArray(initialCapacity)
        private var scores = FloatArray(initialCapacity)
        var size: Int = 0
            private set

        val isEmpty: Boolean
            get() = size == 0

        fun peekLeft(): Int = lefts[0]
        fun peekRight(): Int = rights[0]
        fun peekSize(): Int = sizes[0]

        fun push(left: Int, right: Int, combinedLen: Int, score: Float) {
            if (size == lefts.size) {
                val newCap = lefts.size * 2
                lefts = lefts.copyOf(newCap)
                rights = rights.copyOf(newCap)
                sizes = sizes.copyOf(newCap)
                scores = scores.copyOf(newCap)
            }
            var i = size++
            while (i > 0) {
                val parent = (i - 1) ushr 1
                if (!higherPriority(score, left, scores[parent], lefts[parent])) break
                lefts[i] = lefts[parent]
                rights[i] = rights[parent]
                sizes[i] = sizes[parent]
                scores[i] = scores[parent]
                i = parent
            }
            lefts[i] = left
            rights[i] = right
            sizes[i] = combinedLen
            scores[i] = score
        }

        fun pop() {
            val last = --size
            if (last == 0) return
            val moveLeft = lefts[last]
            val moveRight = rights[last]
            val moveSize = sizes[last]
            val moveScore = scores[last]
            var i = 0
            val half = last ushr 1
            while (i < half) {
                var best = (i shl 1) + 1
                val rightChild = best + 1
                if (rightChild < last &&
                    higherPriority(scores[rightChild], lefts[rightChild], scores[best], lefts[best])
                ) {
                    best = rightChild
                }
                if (!higherPriority(scores[best], lefts[best], moveScore, moveLeft)) break
                lefts[i] = lefts[best]
                rights[i] = rights[best]
                sizes[i] = sizes[best]
                scores[i] = scores[best]
                i = best
            }
            lefts[i] = moveLeft
            rights[i] = moveRight
            sizes[i] = moveSize
            scores[i] = moveScore
        }

        private fun higherPriority(
            scoreA: Float,
            leftA: Int,
            scoreB: Float,
            leftB: Int,
        ): Boolean = scoreA > scoreB || (scoreA == scoreB && leftA < leftB)
    }

    private class ByteTrieNode {
        var pieceId: Int = -1
        private var keys: ByteArray? = null
        private var children: Array<ByteTrieNode>? = null
        private var childCount: Int = 0

        fun insert(bytes: ByteArray, offset: Int, len: Int, id: Int) {
            var node = this
            for (i in 0 until len) {
                node = node.getOrCreateChild(bytes[offset + i])
            }
            node.pieceId = id
        }

        /**
         * Returns `(pieceId shl 32) or matchLen` for the longest `USER_DEFINED` prefix at [start],
         * or `-1L` if no user-defined symbol starts at [start].
         */
        fun longestMatch(buf: ByteArray, start: Int): Long {
            var node: ByteTrieNode? = this
            var bestId = -1
            var bestLen = 0
            var i = start
            while (i < buf.size) {
                node = node!!.findChild(buf[i]) ?: break
                i++
                if (node.pieceId >= 0) {
                    bestId = node.pieceId
                    bestLen = i - start
                }
            }
            if (bestId < 0) return -1L
            return (bestId.toLong() shl 32) or (bestLen.toLong() and 0xFFFF_FFFFL)
        }

        private fun findChild(key: Byte): ByteTrieNode? {
            val k = keys ?: return null
            val c = children ?: return null
            for (i in 0 until childCount) {
                if (k[i] == key) return c[i]
            }
            return null
        }

        private fun getOrCreateChild(key: Byte): ByteTrieNode {
            findChild(key)?.let { return it }
            val existingKeys = keys
            val existingChildren = children
            if (existingKeys == null || existingChildren == null) {
                val newKeys = ByteArray(4)
                val newChildren = Array(4) { ByteTrieNode() }
                newKeys[0] = key
                keys = newKeys
                children = newChildren
                childCount = 1
                return newChildren[0]
            }
            if (childCount == existingKeys.size) {
                val newCap = existingKeys.size * 2
                keys = existingKeys.copyOf(newCap)
                children = existingChildren.copyOf(newCap).let { copy ->
                    Array(newCap) { idx -> copy[idx] ?: ByteTrieNode() }
                }
            }
            val targetKeys = keys!!
            val targetChildren = children!!
            val child = ByteTrieNode()
            targetKeys[childCount] = key
            targetChildren[childCount] = child
            childCount++
            return child
        }
    }

    private class ProtoReader(
        private val data: ByteArray,
        private var pos: Int,
        private val end: Int,
    ) {
        val hasRemaining: Boolean
            get() = pos < end

        val position: Int
            get() = pos

        fun readVarint(): Long {
            var result = 0L
            var shift = 0
            while (shift < 64) {
                if (pos >= end) {
                    throw IllegalArgumentException(
                        "Truncated protobuf varint at byte offset $pos (limit $end)"
                    )
                }
                val b = data[pos++].toInt()
                result = result or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
            }
            throw IllegalArgumentException(
                "Malformed protobuf varint (>10 bytes) ending at byte offset $pos"
            )
        }

        fun readFixed32(): Int {
            if (pos + 4 > end) {
                throw IllegalArgumentException(
                    "Truncated protobuf fixed32 at byte offset $pos (limit $end)"
                )
            }
            val v = (data[pos].toInt() and 0xFF) or
                ((data[pos + 1].toInt() and 0xFF) shl 8) or
                ((data[pos + 2].toInt() and 0xFF) shl 16) or
                ((data[pos + 3].toInt() and 0xFF) shl 24)
            pos += 4
            return v
        }

        fun readFloat(): Float = Float.fromBits(readFixed32())

        fun readLength(): Int {
            val raw = readVarint()
            if (raw < 0L || raw > (end - pos).toLong()) {
                throw IllegalArgumentException(
                    "Invalid protobuf length $raw at byte offset $pos (remaining ${end - pos})"
                )
            }
            return raw.toInt()
        }

        fun readSliceEnd(): Int {
            val len = readLength()
            val sliceEnd = pos + len
            return sliceEnd
        }

        fun advanceTo(newPos: Int) {
            pos = newPos
        }

        fun skipField(wireType: Int, fieldNumber: Int) {
            when (wireType) {
                WIRE_VARINT -> readVarint()
                WIRE_FIXED64 -> {
                    if (pos + 8 > end) {
                        throw IllegalArgumentException(
                            "Truncated protobuf fixed64 for field $fieldNumber at byte offset $pos"
                        )
                    }
                    pos += 8
                }
                WIRE_LENGTH_DELIMITED -> {
                    val len = readLength()
                    pos += len
                }
                WIRE_FIXED32 -> {
                    if (pos + 4 > end) {
                        throw IllegalArgumentException(
                            "Truncated protobuf fixed32 for field $fieldNumber at byte offset $pos"
                        )
                    }
                    pos += 4
                }
                else -> throw IllegalArgumentException(
                    "Unsupported protobuf wire type $wireType for field $fieldNumber at byte offset $pos"
                )
            }
        }
    }

    companion object {
        const val MODEL_URL = "https://storage.googleapis.com/big_vision/gemma_tokenizer.model"
        const val EXPECTED_SHA256 =
            "6969e64047744a44bb3abfb5c50f8de0f7ed8b571d5444426ef931f651d1a0ef"
        const val EXPECTED_BYTE_SIZE = 4_241_111L
        const val EXPECTED_VOCAB_SIZE = 256_000
        const val DEFAULT_SEQUENCE_LENGTH = 64
        const val EXPECTED_PAD_ID = 0
        const val EXPECTED_EOS_ID = 1
        const val EXPECTED_BOS_ID = 2
        const val EXPECTED_UNK_ID = 3

        private const val MODEL_TYPE_UNIGRAM = 1
        private const val MODEL_TYPE_BPE = 2

        private const val PIECE_TYPE_NORMAL = 1
        private const val PIECE_TYPE_USER_DEFINED = 4
        private const val PIECE_TYPE_BYTE = 6

        private const val WIRE_VARINT = 0
        private const val WIRE_FIXED64 = 1
        private const val WIRE_LENGTH_DELIMITED = 2
        private const val WIRE_FIXED32 = 5

        /**
         * ASCII-only lowercasing matching NLS-0 `text_tower.ascii_lower` / `tf.strings.lower`.
         * Non-ASCII uppercase characters (such as `É`, `Ü`, `Ñ`) are preserved verbatim.
         */
        fun asciiLower(text: String): String {
            var needsChange = false
            for (i in text.indices) {
                val c = text[i]
                if (c in 'A'..'Z') {
                    needsChange = true
                    break
                }
            }
            if (!needsChange) return text
            val chars = CharArray(text.length)
            for (i in text.indices) {
                val c = text[i]
                chars[i] = if (c in 'A'..'Z') (c.code + 32).toChar() else c
            }
            return String(chars)
        }

        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            val hexChars = CharArray(digest.size * 2)
            val digits = "0123456789abcdef"
            for (i in digest.indices) {
                val v = digest[i].toInt() and 0xFF
                hexChars[i * 2] = digits[v ushr 4]
                hexChars[i * 2 + 1] = digits[v and 0x0F]
            }
            return String(hexChars)
        }

        /**
         * Loads the pinned Gemma tokenizer from [file], verifying byte size, SHA-256 digest,
         * and protobuf model/normalizer headers before returning an immutable encoder.
         */
        fun fromFile(file: File): GemmaSentencePiece {
            if (!file.exists() || !file.isFile) {
                throw IllegalArgumentException(
                    "Gemma tokenizer model file does not exist or is not a regular file: ${file.absolutePath}"
                )
            }
            return fromBytes(file.readBytes())
        }

        /**
         * Loads the pinned Gemma tokenizer from [bytes], verifying byte size, SHA-256 digest,
         * and protobuf model/normalizer headers before returning an immutable encoder.
         */
        fun fromBytes(bytes: ByteArray): GemmaSentencePiece {
            val actualHash = sha256Hex(bytes)
            if (bytes.size.toLong() != EXPECTED_BYTE_SIZE || actualHash != EXPECTED_SHA256) {
                throw IllegalArgumentException(
                    "Gemma tokenizer digest/size mismatch: expected $EXPECTED_BYTE_SIZE bytes " +
                        "with SHA-256 $EXPECTED_SHA256, got ${bytes.size} bytes with SHA-256 $actualHash"
                )
            }
            return parseModelProto(bytes)
        }

        /**
         * Parses and validates a SentencePiece `ModelProto` without checking the pinned SHA-256.
         * Public entry points ([fromFile], [fromBytes]) always enforce the pinned digest first.
         */
        internal fun parseModelProto(bytes: ByteArray): GemmaSentencePiece {
            val reader = ProtoReader(bytes, 0, bytes.size)

            var pieceBytes = ByteArray(2_000_000)
            var pieceBytesUsed = 0
            var pieceOffsets = IntArray(EXPECTED_VOCAB_SIZE)
            var pieceLengths = ShortArray(EXPECTED_VOCAB_SIZE)
            var pieceScores = FloatArray(EXPECTED_VOCAB_SIZE)
            var pieceTypes = ByteArray(EXPECTED_VOCAB_SIZE)
            var pieceCount = 0

            var hasTrainerSpec = false
            var modelType = MODEL_TYPE_UNIGRAM
            var vocabSize = -1
            var treatWhitespaceAsSuffix = false
            var byteFallback = false
            var unkId = 0
            var bosId = 1
            var eosId = 2
            var padId = -1

            var hasNormalizerSpec = false
            var normalizerName = ""
            var precompiledCharsmapLen = 0
            var normalizationRuleTsvLen = 0
            // SentencePiece NormalizerSpec proto2 defaults are true for these three booleans.
            var addDummyPrefix = true
            var removeExtraWhitespaces = true
            var escapeWhitespaces = true

            while (reader.hasRemaining) {
                val tag = reader.readVarint()
                val fieldNumber = (tag ushr 3).toInt()
                val wireType = (tag and 0x07L).toInt()
                when (fieldNumber) {
                    1 -> {
                        if (wireType != WIRE_LENGTH_DELIMITED) {
                            throw IllegalArgumentException(
                                "ModelProto.pieces expected wire type 2, got $wireType"
                            )
                        }
                        val pieceEnd = reader.readSliceEnd()
                        var spStart = -1
                        var spLen = 0
                        var spScore = 0.0f
                        var spType = PIECE_TYPE_NORMAL

                        val sub = ProtoReader(bytes, reader.position, pieceEnd)
                        while (sub.hasRemaining) {
                            val subTag = sub.readVarint()
                            val subField = (subTag ushr 3).toInt()
                            val subWire = (subTag and 0x07L).toInt()
                            when (subField) {
                                1 -> {
                                    if (subWire != WIRE_LENGTH_DELIMITED) {
                                        throw IllegalArgumentException(
                                            "SentencePiece.piece expected wire type 2, got $subWire"
                                        )
                                    }
                                    spLen = sub.readLength()
                                    spStart = sub.position
                                    sub.advanceTo(spStart + spLen)
                                }
                                2 -> {
                                    if (subWire != WIRE_FIXED32) {
                                        throw IllegalArgumentException(
                                            "SentencePiece.score expected wire type 5, got $subWire"
                                        )
                                    }
                                    spScore = sub.readFloat()
                                }
                                3 -> {
                                    if (subWire != WIRE_VARINT) {
                                        throw IllegalArgumentException(
                                            "SentencePiece.type expected wire type 0, got $subWire"
                                        )
                                    }
                                    spType = sub.readVarint().toInt()
                                }
                                else -> sub.skipField(subWire, subField)
                            }
                        }
                        reader.advanceTo(pieceEnd)

                        if (spLen > Short.MAX_VALUE) {
                            throw IllegalArgumentException(
                                "SentencePiece piece #$pieceCount length $spLen exceeds ${Short.MAX_VALUE}"
                            )
                        }
                        if (pieceCount == pieceOffsets.size) {
                            val newCap = pieceOffsets.size * 2
                            pieceOffsets = pieceOffsets.copyOf(newCap)
                            pieceLengths = pieceLengths.copyOf(newCap)
                            pieceScores = pieceScores.copyOf(newCap)
                            pieceTypes = pieceTypes.copyOf(newCap)
                        }
                        if (pieceBytesUsed + spLen > pieceBytes.size) {
                            val newCap = maxOf(pieceBytes.size * 2, pieceBytesUsed + spLen)
                            pieceBytes = pieceBytes.copyOf(newCap)
                        }
                        pieceOffsets[pieceCount] = pieceBytesUsed
                        pieceLengths[pieceCount] = spLen.toShort()
                        pieceScores[pieceCount] = spScore
                        pieceTypes[pieceCount] = spType.toByte()
                        if (spLen > 0 && spStart >= 0) {
                            System.arraycopy(bytes, spStart, pieceBytes, pieceBytesUsed, spLen)
                            pieceBytesUsed += spLen
                        }
                        pieceCount++
                    }

                    2 -> {
                        if (wireType != WIRE_LENGTH_DELIMITED) {
                            throw IllegalArgumentException(
                                "ModelProto.trainer_spec expected wire type 2, got $wireType"
                            )
                        }
                        hasTrainerSpec = true
                        val specEnd = reader.readSliceEnd()
                        val sub = ProtoReader(bytes, reader.position, specEnd)
                        while (sub.hasRemaining) {
                            val subTag = sub.readVarint()
                            val subField = (subTag ushr 3).toInt()
                            val subWire = (subTag and 0x07L).toInt()
                            when (subField) {
                                3 -> modelType = sub.readVarint().toInt()
                                4 -> vocabSize = sub.readVarint().toInt()
                                24 -> treatWhitespaceAsSuffix = sub.readVarint() != 0L
                                35 -> byteFallback = sub.readVarint() != 0L
                                40 -> unkId = sub.readVarint().toInt()
                                41 -> bosId = sub.readVarint().toInt()
                                42 -> eosId = sub.readVarint().toInt()
                                43 -> padId = sub.readVarint().toInt()
                                else -> sub.skipField(subWire, subField)
                            }
                        }
                        reader.advanceTo(specEnd)
                    }

                    3 -> {
                        if (wireType != WIRE_LENGTH_DELIMITED) {
                            throw IllegalArgumentException(
                                "ModelProto.normalizer_spec expected wire type 2, got $wireType"
                            )
                        }
                        hasNormalizerSpec = true
                        val specEnd = reader.readSliceEnd()
                        val sub = ProtoReader(bytes, reader.position, specEnd)
                        while (sub.hasRemaining) {
                            val subTag = sub.readVarint()
                            val subField = (subTag ushr 3).toInt()
                            val subWire = (subTag and 0x07L).toInt()
                            when (subField) {
                                1 -> {
                                    val len = sub.readLength()
                                    normalizerName = String(bytes, sub.position, len, Charsets.UTF_8)
                                    sub.advanceTo(sub.position + len)
                                }
                                2 -> {
                                    precompiledCharsmapLen = sub.readLength()
                                    sub.advanceTo(sub.position + precompiledCharsmapLen)
                                }
                                3 -> addDummyPrefix = sub.readVarint() != 0L
                                4 -> removeExtraWhitespaces = sub.readVarint() != 0L
                                5 -> escapeWhitespaces = sub.readVarint() != 0L
                                6 -> {
                                    normalizationRuleTsvLen = sub.readLength()
                                    sub.advanceTo(sub.position + normalizationRuleTsvLen)
                                }
                                else -> sub.skipField(subWire, subField)
                            }
                        }
                        reader.advanceTo(specEnd)
                    }

                    else -> reader.skipField(wireType, fieldNumber)
                }
            }

            if (!hasTrainerSpec) {
                throw IllegalArgumentException("ModelProto missing required trainer_spec")
            }
            if (!hasNormalizerSpec) {
                throw IllegalArgumentException("ModelProto missing required normalizer_spec")
            }
            if (modelType != MODEL_TYPE_BPE) {
                throw IllegalArgumentException(
                    "Unsupported SentencePiece model_type=$modelType; expected BPE ($MODEL_TYPE_BPE)"
                )
            }
            if (vocabSize != EXPECTED_VOCAB_SIZE || pieceCount != EXPECTED_VOCAB_SIZE) {
                throw IllegalArgumentException(
                    "Unexpected vocab size: trainer_spec.vocab_size=$vocabSize, " +
                        "pieces=$pieceCount, expected $EXPECTED_VOCAB_SIZE"
                )
            }
            if (bosId != EXPECTED_BOS_ID || eosId != EXPECTED_EOS_ID ||
                padId != EXPECTED_PAD_ID || unkId != EXPECTED_UNK_ID
            ) {
                throw IllegalArgumentException(
                    "Unexpected special token IDs: bos=$bosId eos=$eosId pad=$padId unk=$unkId " +
                        "(expected bos=$EXPECTED_BOS_ID eos=$EXPECTED_EOS_ID pad=$EXPECTED_PAD_ID unk=$EXPECTED_UNK_ID)"
                )
            }
            if (!byteFallback) {
                throw IllegalArgumentException(
                    "Expected trainer_spec.byte_fallback=true, got false"
                )
            }
            if (treatWhitespaceAsSuffix) {
                throw IllegalArgumentException(
                    "Unsupported trainer_spec.treat_whitespace_as_suffix=true"
                )
            }
            if (normalizerName != "identity" ||
                precompiledCharsmapLen != 0 ||
                normalizationRuleTsvLen != 0 ||
                addDummyPrefix ||
                removeExtraWhitespaces ||
                !escapeWhitespaces
            ) {
                throw IllegalArgumentException(
                    "Unsupported NormalizerSpec: name='$normalizerName', " +
                        "precompiled_charsmap=$precompiledCharsmapLen bytes, " +
                        "normalization_rule_tsv=$normalizationRuleTsvLen bytes, " +
                        "add_dummy_prefix=$addDummyPrefix, " +
                        "remove_extra_whitespaces=$removeExtraWhitespaces, " +
                        "escape_whitespaces=$escapeWhitespaces"
                )
            }

            val trimmedPieceBytes = if (pieceBytesUsed == pieceBytes.size) {
                pieceBytes
            } else {
                pieceBytes.copyOf(pieceBytesUsed)
            }
            val finalOffsets = if (pieceCount == pieceOffsets.size) {
                pieceOffsets
            } else {
                pieceOffsets.copyOf(pieceCount)
            }
            val finalLengths = if (pieceCount == pieceLengths.size) {
                pieceLengths
            } else {
                pieceLengths.copyOf(pieceCount)
            }
            val finalScores = if (pieceCount == pieceScores.size) {
                pieceScores
            } else {
                pieceScores.copyOf(pieceCount)
            }

            var normalCount = 0
            for (id in 0 until pieceCount) {
                if (pieceTypes[id].toInt() == PIECE_TYPE_NORMAL) normalCount++
            }
            var tableCap = 1
            while (tableCap < normalCount * 2) {
                tableCap = tableCap shl 1
            }
            val normalTable = IntArray(tableCap) { -1 }
            val normalMask = tableCap - 1

            val bytePieceIds = IntArray(256) { -1 }
            var bytePiecesFound = 0
            val userDefinedTrie = ByteTrieNode()

            for (id in 0 until pieceCount) {
                val offset = finalOffsets[id]
                val len = finalLengths[id].toInt()
                when (pieceTypes[id].toInt()) {
                    PIECE_TYPE_NORMAL -> {
                        var slot = hashBytes(trimmedPieceBytes, offset, len) and normalMask
                        while (normalTable[slot] >= 0) {
                            slot = (slot + 1) and normalMask
                        }
                        normalTable[slot] = id
                    }
                    PIECE_TYPE_USER_DEFINED -> {
                        if (len > 0) {
                            userDefinedTrie.insert(trimmedPieceBytes, offset, len, id)
                        }
                    }
                    PIECE_TYPE_BYTE -> {
                        val byteVal = parseBytePieceValue(trimmedPieceBytes, offset, len)
                        if (byteVal < 0) {
                            throw IllegalArgumentException(
                                "Malformed BYTE piece at id=$id: " +
                                    "'${String(trimmedPieceBytes, offset, len, Charsets.UTF_8)}'"
                            )
                        }
                        if (bytePieceIds[byteVal] < 0) {
                            bytePieceIds[byteVal] = id
                            bytePiecesFound++
                        }
                    }
                }
            }

            if (bytePiecesFound != 256) {
                throw IllegalArgumentException(
                    "Incomplete byte-fallback table: found $bytePiecesFound of 256 <0x00>..<0xFF> pieces"
                )
            }

            return GemmaSentencePiece(
                vocabSize = pieceCount,
                padId = padId,
                eosId = eosId,
                bosId = bosId,
                unkId = unkId,
                pieceBytes = trimmedPieceBytes,
                pieceOffsets = finalOffsets,
                pieceLengths = finalLengths,
                pieceScores = finalScores,
                normalTable = normalTable,
                normalTableMask = normalMask,
                bytePieceIds = bytePieceIds,
                userDefinedTrie = userDefinedTrie,
            )
        }

        private fun escapeSpacesToMetaspaceUtf8(text: String): ByteArray {
            val rawUtf8 = text.toByteArray(Charsets.UTF_8)
            var spaceCount = 0
            for (b in rawUtf8) {
                if (b == 0x20.toByte()) spaceCount++
            }
            if (spaceCount == 0) return rawUtf8
            val out = ByteArray(rawUtf8.size + spaceCount * 2)
            var dst = 0
            for (b in rawUtf8) {
                if (b == 0x20.toByte()) {
                    // UTF-8 encoding of U+2581 ('▁'): E2 96 81
                    out[dst++] = 0xE2.toByte()
                    out[dst++] = 0x96.toByte()
                    out[dst++] = 0x81.toByte()
                } else {
                    out[dst++] = b
                }
            }
            return out
        }

        private fun utf8CodePointLength(buf: ByteArray, pos: Int): Int {
            val b0 = buf[pos].toInt() and 0xFF
            val expected = when {
                b0 < 0x80 -> 1
                (b0 and 0xE0) == 0xC0 -> 2
                (b0 and 0xF0) == 0xE0 -> 3
                (b0 and 0xF8) == 0xF0 -> 4
                else -> 1
            }
            return minOf(expected, buf.size - pos)
        }

        private fun parseBytePieceValue(buf: ByteArray, offset: Int, len: Int): Int {
            // Expected format: "<0xHH>" (6 ASCII bytes)
            if (len != 6) return -1
            if (buf[offset] != '<'.code.toByte() ||
                buf[offset + 1] != '0'.code.toByte() ||
                buf[offset + 2] != 'x'.code.toByte() ||
                buf[offset + 5] != '>'.code.toByte()
            ) {
                return -1
            }
            val hi = hexNibble(buf[offset + 3].toInt() and 0xFF)
            val lo = hexNibble(buf[offset + 4].toInt() and 0xFF)
            if (hi < 0 || lo < 0) return -1
            return (hi shl 4) or lo
        }

        private fun hexNibble(ch: Int): Int = when (ch) {
            in '0'.code..'9'.code -> ch - '0'.code
            in 'A'.code..'F'.code -> ch - 'A'.code + 10
            in 'a'.code..'f'.code -> ch - 'a'.code + 10
            else -> -1
        }

        private fun hashBytes(buf: ByteArray, start: Int, len: Int): Int {
            var h = 0x811c9dc5.toInt()
            val end = start + len
            for (i in start until end) {
                h = (h xor (buf[i].toInt() and 0xFF)) * 0x01000193
            }
            h = h xor (h ushr 16)
            return h
        }

        private fun bytesEqual(
            a: ByteArray,
            aStart: Int,
            b: ByteArray,
            bStart: Int,
            len: Int,
        ): Boolean {
            for (i in 0 until len) {
                if (a[aStart + i] != b[bStart + i]) return false
            }
            return true
        }
    }
}
