package org.taigaui.designtokens

internal fun levenshteinDistance(
    left: String,
    right: String,
): Int {
    var previous = IntArray(right.length + 1) { index -> index }
    var current = IntArray(right.length + 1)

    left.forEachIndexed { leftIndex, leftCharacter ->
        current[0] = leftIndex + 1

        right.forEachIndexed { rightIndex, rightCharacter ->
            val insertion = current[rightIndex] + 1
            val deletion = previous[rightIndex + 1] + 1
            val substitution = previous[rightIndex] + if (leftCharacter == rightCharacter) 0 else 1

            current[rightIndex + 1] = minOf(insertion, deletion, substitution)
        }

        val swap = previous
        previous = current
        current = swap
    }

    return previous[right.length]
}
