package com.shomer.contacts.helpers

import android.graphics.Bitmap
import com.shomer.contacts.R
import com.shomer.contacts.activities.SimpleActivity
import org.fossify.commons.extensions.toast
import org.fossify.commons.models.contacts.Contact

/** All list destinations share provider snapshot ownership, but keep their own navigation. */
interface ContactProjectionOwner {
    fun currentListUsable(): Boolean
    fun rowFocusGeneration(): Long
    fun requestCompleteList() {}
    fun loadPrivateListThumbnail(contact: Contact, deliver: (Bitmap) -> Unit)
    fun withCurrentContacts(shown: List<Contact>, stillCurrent: () -> Boolean = { true }, action: (ArrayList<Contact>) -> Unit)
}

/** Bounded, one-at-a-time exact-row hydration for picker/group actions. */
internal class ProjectionActionGate(
    private val owner: SimpleActivity, private val lists: ContactListRepository,
    private val preview: () -> ListPreview?, private val navigation: () -> Long,
    private val unavailable: () -> Unit,
) {
    private var sequence=0L
    private var waiting=false

    fun cancel() { sequence++; waiting=false }

    fun resolve(shown:List<Contact>, stillCurrent:()->Boolean, action:(ArrayList<Contact>)->Unit) {
        val snapshot=preview()
        if(waiting || snapshot==null || !lists.current(snapshot) || shown.isEmpty() ||
            shown.any { snapshot.rowsByIdentity[it.listIdentity()]!==it }) {
            owner.toast(R.string.contacts_loading_preview)
            return
        }
        waiting=true
        val request=++sequence
        val nav=navigation()
        owner.window.decorView.postDelayed({
            if(waiting && request==sequence) {
                cancel()
                if(!owner.isFinishing && !owner.isDestroyed) owner.toast(R.string.contacts_load_timed_out)
            }
        },10000L)
        if(!lists.runAction {
            val fresh=lists.resolveRows(snapshot,shown)
            owner.runOnUiThread {
                if(request!=sequence) return@runOnUiThread
                waiting=false
                if(owner.isDestroyed || owner.isFinishing || !owner.hasWindowFocus() ||
                    preview()!==snapshot || nav!=navigation() || !stillCurrent()) return@runOnUiThread
                if(fresh==null || !lists.current(snapshot)) {
                    owner.toast(R.string.contacts_row_changed)
                    unavailable()
                } else action(fresh)
            }
        }) { waiting=false; owner.toast(R.string.contacts_loading_preview) }
    }
}
