package com.shomer.contacts.helpers

import org.joda.time.DateTime
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal object AutomaticBackupPlan {
    /** A backup is missed when none was made since the last six o'clock. */
    fun isMissed(lastBackup: Long, now: DateTime): Boolean = lastBackup < next(now).minusDays(1).millis

    fun next(now: DateTime): DateTime {
        val atSix = now.withTime(6, 0, 0, 0)
        return if (atSix.isAfter(now)) atSix else atSix.plusDays(1)
    }

    fun filename(pattern: String, now: DateTime): String? {
        val name = pattern.ifBlank { "contacts_%Y%M%D_%h%m%s" }
            .replace("%Y", now.toString("yyyy")).replace("%M", now.toString("MM"))
            .replace("%D", now.toString("dd")).replace("%h", now.toString("HH"))
            .replace("%m", now.toString("mm")).replace("%s", now.toString("ss"))
        return name.takeIf { it.isNotBlank() && it != "." && it != ".." &&
            it.none { char -> char == '/' || char == '\\' || char.isISOControl() } }?.plus(".vcf")
    }

    /** SAF generally can't atomically replace an existing document; keep the old copy. */
    fun nextDocumentName(preferred: String, exists: (String) -> Boolean): String {
        if (!exists(preferred)) return preferred
        val base = preferred.removeSuffix(".vcf")
        for (i in 1..9999) {
            val candidate = "${base}_$i.vcf"
            if (!exists(candidate)) return candidate
        }
        throw IOException("No available backup name")
    }

    /** Write beside the destination, then atomically publish; failures never truncate the old copy. */
    fun publishLocal(folder: File, name: String, fill: (File) -> Unit) {
        Files.createDirectories(folder.toPath())
        val pending = File.createTempFile(".contacts-backup-", ".partial", folder)
        try {
            fill(pending)
            Files.move(pending.toPath(), File(folder, name).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            pending.delete()
        }
    }
}
