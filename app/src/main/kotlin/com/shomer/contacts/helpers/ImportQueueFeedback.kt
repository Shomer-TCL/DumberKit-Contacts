package com.shomer.contacts.helpers

internal object ImportQueueFeedback {
    /** Late scheduler errors never overwrite a checkpoint or a replacement job. */
    fun applies(active: Boolean, unchangedSinceEnqueue: Boolean): Boolean =
        active && unchangedSinceEnqueue
}
