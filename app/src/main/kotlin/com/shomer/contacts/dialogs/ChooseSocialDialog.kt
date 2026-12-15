package com.shomer.contacts.dialogs

import com.shomer.contacts.dpad.installOwnedDpadDialog
import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.RadioGroup
import androidx.appcompat.app.AlertDialog
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.commons.extensions.toast
import org.fossify.commons.models.contacts.SocialAction
import com.shomer.contacts.databinding.DialogChooseSocialBinding
import com.shomer.contacts.databinding.ItemChooseSocialBinding
import com.shomer.contacts.extensions.getPackageDrawable
import com.shomer.contacts.helpers.applyDpadFocusHighlight
import com.shomer.contacts.R

class ChooseSocialDialog(val activity: Activity, actions: List<SocialAction>, val callback: (action: SocialAction) -> Unit) {
    private var dialog: AlertDialog? = null

    init {
        if (actions.isEmpty()) {
            activity.toast(R.string.contacts_no_social_actions)
        } else {
            showActions(actions)
        }
    }

    private fun showActions(actions: List<SocialAction>) {
        val binding = DialogChooseSocialBinding.inflate(activity.layoutInflater)
        val rows = ArrayList<View>()
        actions.sortedBy { it.type }.forEach { action ->
            val item = ItemChooseSocialBinding.inflate(activity.layoutInflater, binding.dialogChooseSocial, false).apply {
                itemSocialLabel.text = action.label
                root.isFocusable = true
                root.applyDpadFocusHighlight()
                root.setOnClickListener {
                    val showing = dialog?.takeIf { it.isShowing } ?: return@setOnClickListener
                    dialog = null
                    showing.dismiss()
                    if (!activity.isFinishing && !activity.isDestroyed) callback(action)
                }

                val drawable = activity.getPackageDrawable(action.packageName)
                if (drawable == null) {
                    itemSocialImage.beGone()
                } else {
                    itemSocialImage.setImageDrawable(drawable)
                }
            }

            rows.add(item.root)
            binding.dialogChooseSocial.addView(item.root, RadioGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        val builder = activity.getAlertDialogBuilder()
        activity.setupDialogStuff(binding.root, builder) { alertDialog ->
            dialog = alertDialog
            installOwnedDpadDialog(alertDialog, activity)
            binding.root.post {
                if (alertDialog.isShowing && binding.root.isAttachedToWindow) rows.firstOrNull()?.requestFocusFromTouch()
            }
        }
    }
}
