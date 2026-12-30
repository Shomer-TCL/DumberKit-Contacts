package com.shomer.contacts.adapters

import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Filter
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.request.RequestOptions
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.normalizeString
import org.fossify.commons.models.contacts.Contact
import com.shomer.contacts.activities.SimpleActivity
import com.shomer.contacts.databinding.ItemAutocompleteNameNumberBinding
import com.shomer.contacts.helpers.NameSuggestionIndex
import com.shomer.contacts.theme.ShomerInitial
import com.shomer.contacts.theme.applyShomerCard
import com.shomer.contacts.theme.shomerLook

class AutoCompleteTextViewAdapter(
    val activity: SimpleActivity,
    val contacts: ArrayList<Contact>,
    private val suggestions: NameSuggestionIndex,
    private val currentEpoch: (String) -> Long?
) : ArrayAdapter<Contact>(activity, 0, contacts) {
    var resultList = ArrayList<Contact>()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val contact = resultList[position]
        var listItem = convertView
        val nameToUse=suggestions.label(contact)
        if (listItem == null || listItem.tag != nameToUse.isNotEmpty()) {
            listItem = ItemAutocompleteNameNumberBinding.inflate(activity.layoutInflater, parent, false).root
        }

        val placeholder=ShomerInitial(activity,nameToUse)
        ItemAutocompleteNameNumberBinding.bind(listItem).apply {
            root.applyShomerCard()
            itemAutocompleteName.setTextColor(context.getProperTextColor())
            itemAutocompleteNumber.setTextColor(context.shomerLook().dim)

            root.tag = nameToUse.isNotEmpty()
            itemAutocompleteName.text = nameToUse
            contact.phoneNumbers.apply {
                val phoneNumber = firstOrNull { it.isPrimary }?.normalizedNumber ?: firstOrNull()?.normalizedNumber
                if (phoneNumber.isNullOrEmpty()) {
                    itemAutocompleteNumber.beGone()
                } else {
                    itemAutocompleteNumber.visibility = View.VISIBLE
                    itemAutocompleteNumber.text = phoneNumber
                }
            }

            val options = RequestOptions()
                .diskCacheStrategy(if(contact.isPrivate()) DiskCacheStrategy.NONE else DiskCacheStrategy.RESOURCE)
                .skipMemoryCache(contact.isPrivate())
                .error(placeholder)
                .centerCrop()

            Glide.with(context)
                .load(contact.thumbnailUri.ifEmpty { contact.photoUri })
                .placeholder(placeholder)
                .apply(options)
                .apply(RequestOptions.circleCropTransform())
                .into(itemAutocompleteImage)
        }

        return listItem
    }

    /** One filter per field. Android coalesces pending constraints; stale results never touch the popup. */
    private val fieldFilter = object : Filter() {
        override fun performFiltering(constraint: CharSequence?): FilterResults {
            val query = constraint?.toString().orEmpty()
            val matches=suggestions.find(query)
            return FilterResults().apply {
                values = matches
                count = matches.size
            }
        }

        override fun publishResults(constraint: CharSequence?, results: FilterResults?) {
            val current = currentEpoch(constraint?.toString().orEmpty())
            if (results == null) return
            if (current == null) {
                results.count = 0
                return
            }
            resultList.clear()
            @Suppress("UNCHECKED_CAST")
            resultList.addAll(results.values as List<Contact>)
            if (resultList.isEmpty()) notifyDataSetInvalidated() else notifyDataSetChanged()
        }

        override fun convertResultToString(resultValue: Any?) = (resultValue as? Contact)?.let(suggestions::label)
    }

    override fun getFilter(): Filter = fieldFilter

    override fun getItem(index: Int) = resultList[index]

    override fun getCount() = resultList.size
}
