package com.shomer.contacts.helpers

internal enum class ImportOutcome { IMPORTED, FAILED, UNCERTAIN, DUPLICATE }

/** Update this on durable storage before and after every provider write. */
internal data class ImportCheckpoint(
    val next: Int = 0,
    val imported: Int = 0,
    val failed: Int = 0,
    val uncertain: Int = 0,
    val writing: Boolean = false,
    val duplicates: Int = 0,
) {
    /** Reject damaged journal positions instead of silently skipping or replaying contacts. */
    fun isConsistent(total: Int): Boolean =
        total >= 0 && next in 0..total && imported >= 0 && failed >= 0 && uncertain >= 0 && duplicates >= 0 &&
            imported.toLong() + failed + uncertain + duplicates == next.toLong() && (!writing || next < total)

    fun begin(): ImportCheckpoint {
        check(!writing)
        return copy(writing = true)
    }

    fun finish(outcome: ImportOutcome): ImportCheckpoint {
        check(writing)
        return copy(
            next = next + 1,
            imported = imported + if (outcome == ImportOutcome.IMPORTED) 1 else 0,
            failed = failed + if (outcome == ImportOutcome.FAILED) 1 else 0,
            uncertain = uncertain + if (outcome == ImportOutcome.UNCERTAIN) 1 else 0,
            duplicates = duplicates + if (outcome == ImportOutcome.DUPLICATE) 1 else 0,
            writing = false,
        )
    }

    // The provider and our checkpointer cannot share a transaction. If we died
    // between the two commits, that one card might have been written. Never replay it.
    fun onRestart() = if (writing) finish(ImportOutcome.UNCERTAIN) else this
}
