package com.shomer.contacts.adapters

import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.viewbinding.ViewBinding
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.signature.ObjectKey
import org.fossify.commons.extensions.*
import org.fossify.commons.models.contacts.Contact
import org.fossify.commons.views.MyAppCompatCheckbox
import org.fossify.commons.views.MyRecyclerView
import com.shomer.contacts.activities.SimpleActivity
import com.shomer.contacts.R
import com.shomer.contacts.databinding.ItemAddFavoriteWithNumberBinding
import com.shomer.contacts.databinding.ItemAddFavoriteWithoutNumberBinding
import com.shomer.contacts.extensions.config

import com.shomer.contacts.helpers.applyDpadFocusHighlight
import com.shomer.contacts.theme.shomerLook
import com.shomer.contacts.theme.applyShomerCard
import com.shomer.contacts.theme.ShomerInitial
import com.shomer.contacts.helpers.ContactSelection

class SelectContactsAdapter(
    val activity: SimpleActivity, var contacts: ArrayList<Contact>, private val selectedContacts: ArrayList<Contact>, private val allowPickMultiple: Boolean,
    recyclerView: MyRecyclerView, private val itemClick: ((Contact) -> Unit)? = null
) :
    RecyclerView.Adapter<SelectContactsAdapter.ViewHolder>() {
    private val selection = ContactSelection(selectedContacts.map { it.id to it.isPrivate() })
    private val config = activity.config
    private val adjustedPrimaryColor = activity.shomerLook().match
    private val fontSize = activity.getTextSize()

    private val showContactThumbnails = config.showContactThumbnails
    private val showPhoneNumbers = config.showPhoneNumbers
    private val itemBindingClass = if (showPhoneNumbers) Binding.WithNumber else Binding.WithoutNumber
    private var textToHighlight = ""

    init {
        if (recyclerView.itemDecorationCount > 0) {
            recyclerView.removeItemDecorationAt(0)
        }
    }

    fun getSelectedItems() = contacts.filter { selection.contains(it.id to it.isPrivate()) }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = itemBindingClass.inflate(activity.layoutInflater, parent, false)
        return ViewHolder(binding.root)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.itemView.setTag(R.id.dpad_contact_binding, Any())
        val contact = contacts[position]
        holder.bindView(contact)
    }

    override fun getItemCount() = contacts.size

    override fun onViewRecycled(holder: ViewHolder) {
        super.onViewRecycled(holder)
        if (!activity.isDestroyed && !activity.isFinishing) {
            Glide.with(activity).clear(itemBindingClass.bind(holder.itemView).contactTmb)
        }
    }

    inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        fun bindView(contact: Contact): View {
            itemBindingClass.bind(itemView).apply {
                val key = contact.id to contact.isPrivate()
                contactCheckbox.isChecked = selection.contains(key)
                contactCheckbox.beVisibleIf(allowPickMultiple)
                // keypad phones: the row is the one D-pad stop, OK toggles its checkbox
                contactCheckbox.isFocusable = false
                contactCheckbox.isClickable = false
                root.applyShomerCard()
                root.applyDpadFocusHighlight()
                contactCheckbox.setColors(root.context.getProperTextColor(), root.context.getProperPrimaryColor(), root.context.getProperBackgroundColor())
                val textColor = root.context.getProperTextColor()

                val fullName = contact.getNameToDisplay()
                contactName.text = if (textToHighlight.isEmpty()) fullName else {
                    if (fullName.contains(textToHighlight, true)) {
                        fullName.highlightTextPart(textToHighlight, adjustedPrimaryColor)
                    } else {
                        fullName.highlightTextFromNumbers(textToHighlight, adjustedPrimaryColor)
                    }
                }

                contactName.setTextColor(textColor)
                contactName.setTextSize(TypedValue.COMPLEX_UNIT_PX, fontSize*0.94f)

                contactNumber?.apply {
                    val phoneNumberToUse = if (textToHighlight.isEmpty()) {
                        contact.phoneNumbers.firstOrNull()
                    } else {
                        contact.phoneNumbers.firstOrNull { it.value.contains(textToHighlight) } ?: contact.phoneNumbers.firstOrNull()
                    }

                    val numberText = phoneNumberToUse?.value ?: ""
                    text = if (textToHighlight.isEmpty()) numberText else numberText.highlightTextPart(textToHighlight, adjustedPrimaryColor, false, true)
                    setTextColor(activity.shomerLook().dim)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, fontSize*0.81f)
                }

                root.setOnClickListener {
                    if (bindingAdapterPosition == RecyclerView.NO_POSITION) return@setOnClickListener
                    if (itemClick != null) {
                        itemClick.invoke(contact)
                    } else {
                        contactCheckbox.isChecked = selection.toggle(key)
                    }
                }

                contactTmb.beVisibleIf(showContactThumbnails)

                if (showContactThumbnails) {
                    val avatarName = when {
                        contact.isABusinessContact() -> contact.getFullCompany()
                        config.startNameWithSurname -> contact.surname
                        else -> contact.firstName
                    }

                    val placeholderImage = ShomerInitial(root.context, avatarName)

                    if (contact.photoUri.isEmpty() && contact.photo == null) {
                        Glide.with(activity).clear(contactTmb)
                        contactTmb.setImageDrawable(placeholderImage)
                    } else {
                        val options = RequestOptions()
                            .signature(ObjectKey(contact.getSignatureKey()))
                            .diskCacheStrategy(if(contact.isPrivate()) DiskCacheStrategy.NONE else DiskCacheStrategy.RESOURCE)
                            .skipMemoryCache(contact.isPrivate())
                            .placeholder(placeholderImage)
                            .error(placeholderImage)
                            .centerCrop()

                        val itemToLoad: Any? = if (contact.photoUri.isNotEmpty()) {
                            contact.thumbnailUri.ifEmpty { contact.photoUri }
                        } else {
                            contact.photo
                        }

                        Glide.with(activity)
                            .load(itemToLoad)
                            .apply(options)
                            .apply(RequestOptions.circleCropTransform())
                            .into(contactTmb)
                    }
                }
            }

            return itemView
        }

    }

    private sealed interface Binding {

        fun inflate(layoutInflater: LayoutInflater, viewGroup: ViewGroup, attachToRoot: Boolean): ItemAddFavoriteBinding
        fun bind(view: View): ItemAddFavoriteBinding


        data object WithNumber : Binding {
            override fun inflate(layoutInflater: LayoutInflater, viewGroup: ViewGroup, attachToRoot: Boolean): ItemAddFavoriteBinding {
                return ItemAddFavoriteWithNumberBindingAdapter(ItemAddFavoriteWithNumberBinding.inflate(layoutInflater, viewGroup, attachToRoot))
            }

            override fun bind(view: View): ItemAddFavoriteBinding {
                return ItemAddFavoriteWithNumberBindingAdapter(ItemAddFavoriteWithNumberBinding.bind(view))
            }
        }

        data object WithoutNumber : Binding {
            override fun inflate(layoutInflater: LayoutInflater, viewGroup: ViewGroup, attachToRoot: Boolean): ItemAddFavoriteBinding {
                return ItemAddFavoriteWithoutNumberBindingAdapter(ItemAddFavoriteWithoutNumberBinding.inflate(layoutInflater, viewGroup, attachToRoot))
            }

            override fun bind(view: View): ItemAddFavoriteBinding {
                return ItemAddFavoriteWithoutNumberBindingAdapter(ItemAddFavoriteWithoutNumberBinding.bind(view))
            }
        }
    }

    private interface ItemAddFavoriteBinding : ViewBinding {
        val contactName: TextView
        val contactNumber: TextView?
        val contactTmb: ImageView
        val contactCheckbox: MyAppCompatCheckbox
    }

    private class ItemAddFavoriteWithoutNumberBindingAdapter(val binding: ItemAddFavoriteWithoutNumberBinding) : ItemAddFavoriteBinding {
        override val contactName: TextView = binding.contactName
        override val contactNumber: TextView? = null
        override val contactTmb: ImageView = binding.contactTmb
        override val contactCheckbox: MyAppCompatCheckbox = binding.contactCheckbox
        override fun getRoot(): View = binding.root
    }

    private class ItemAddFavoriteWithNumberBindingAdapter(val binding: ItemAddFavoriteWithNumberBinding) : ItemAddFavoriteBinding {
        override val contactName: TextView = binding.contactName
        override val contactNumber: TextView = binding.contactNumber
        override val contactTmb: ImageView = binding.contactTmb
        override val contactCheckbox: MyAppCompatCheckbox = binding.contactCheckbox
        override fun getRoot(): View = binding.root
    }
}
