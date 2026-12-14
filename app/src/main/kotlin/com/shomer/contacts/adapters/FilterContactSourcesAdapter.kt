package com.shomer.contacts.adapters

import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.helpers.SMT_PRIVATE
import org.fossify.commons.models.contacts.ContactSource
import com.shomer.contacts.activities.SimpleActivity
import com.shomer.contacts.databinding.ItemFilterContactSourceBinding
import com.shomer.contacts.helpers.ExportAccounts
import com.shomer.contacts.helpers.applyDpadFocusHighlight

class FilterContactSourcesAdapter(
    val activity: SimpleActivity,
    private val contactSources: List<ContactSource>,
    private val displayContactSources: List<String>,
    private val exactOnly: Boolean = false
) : RecyclerView.Adapter<FilterContactSourcesAdapter.ViewHolder>() {

    private val selectedKeys = HashSet<String>()
    private var counts = emptyMap<String, Int>()
    private val countPayload = Any()

    /** Keep adapter, row identities, selection and focus when the counts arrive. */
    fun showCounts(updated: Map<String, Int>) {
        val changed = contactSources.indices.filter {
            val key = ExportAccounts.key(contactSources[it])
            counts[key] != updated[key]
        }
        counts = updated
        changed.forEach { notifyItemChanged(it, countPayload) }
    }

    init {
        contactSources.forEach { source ->
            if (if (exactOnly) ExportAccounts.key(source) in displayContactSources else
                    source.name in displayContactSources || (source.type == SMT_PRIVATE && SMT_PRIVATE in displayContactSources)) {
                selectedKeys.add(ExportAccounts.key(source))
            }
        }
    }

    private fun toggleItemSelection(select: Boolean, contactSource: ContactSource, position: Int) {
        if (select) {
            selectedKeys.add(ExportAccounts.key(contactSource))
        } else {
            selectedKeys.remove(ExportAccounts.key(contactSource))
        }

        if (position in contactSources.indices) notifyItemChanged(position)
    }

    fun getSelectedContactSources() = contactSources.filter { selectedKeys.contains(ExportAccounts.key(it)) }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        return ViewHolder(ItemFilterContactSourceBinding.inflate(activity.layoutInflater, parent, false).root)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val contactSource = contactSources[position]
        holder.bindView(contactSource)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it === countPayload }) {
            holder.bindCount(contactSources[position])
        } else super.onBindViewHolder(holder, position, payloads)
    }

    override fun getItemCount() = contactSources.size

    inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        fun bindView(contactSource: ContactSource): View {
            val isSelected = selectedKeys.contains(ExportAccounts.key(contactSource))
            ItemFilterContactSourceBinding.bind(itemView).apply {
                filterContactSourceCheckbox.isChecked = isSelected
                filterContactSourceCheckbox.setColors(activity.getProperTextColor(), activity.getProperPrimaryColor(), activity.getProperBackgroundColor())
                bindCount(contactSource)
                filterContactSourceCheckbox.isFocusable = false
                filterContactSourceHolder.isFocusable = true
                filterContactSourceHolder.applyDpadFocusHighlight()
                filterContactSourceHolder.setOnClickListener {
                    val current = bindingAdapterPosition
                    if (current != RecyclerView.NO_POSITION && contactSources.getOrNull(current) === contactSource) {
                        toggleItemSelection(ExportAccounts.key(contactSource) !in selectedKeys, contactSource, current)
                    }
                }
            }

            return itemView
        }

        fun bindCount(contactSource: ContactSource) {
            val count = counts[ExportAccounts.key(contactSource)] ?: contactSource.count
            val countText = if (count >= 0) " ($count)" else ""
            ItemFilterContactSourceBinding.bind(itemView).filterContactSourceCheckbox.text =
                "${contactSource.publicName}$countText"
        }
    }
}
