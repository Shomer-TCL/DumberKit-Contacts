package com.shomer.contacts.helpers

import android.content.Context
import android.database.Cursor
import android.provider.ContactsContract.CommonDataKinds.*
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.Groups
import android.provider.ContactsContract.RawContacts
import org.fossify.commons.databases.ContactsDatabase
import org.fossify.commons.extensions.normalizePhoneNumber
import org.fossify.commons.extensions.normalizeString
import org.fossify.commons.extensions.getPrivateContactSource
import org.fossify.commons.extensions.groupsDB
import org.fossify.commons.helpers.*
import org.fossify.commons.models.contacts.Contact
import org.fossify.commons.models.contacts.Group

/** Read-only first-list projection. No new provider or private-store writes, no photo BLOBs. */
internal object FastListReader {
    private fun Cursor.text(column:String)=getString(getColumnIndexOrThrow(column)).orEmpty()
    private fun Cursor.nullText(column:String)=getString(getColumnIndexOrThrow(column))
    private fun Cursor.int(column:String)=getInt(getColumnIndexOrThrow(column))
    private fun Cursor.long(column:String)=getLong(getColumnIndexOrThrow(column))

    internal fun exactSourceAllowed(account:EditorAccount,sources:Set<String>,ignored:Set<String>):Boolean {
        val id="${account.name.orEmpty()}:${account.type.orEmpty()}"
        return id in sources && id !in ignored
    }

    fun read(context:Context, policy:ListPolicy,epoch:Long,full:Boolean=false,signal:android.os.CancellationSignal?=null):ListPreview {
        check(policy.unlocked)
        // This is the existing single source discovery. It retains the one-time local-account
        // initialization in Commons and the MediaTek account-less ':' correction.
        val sources=if(policy.read) context.contactSourcesWithLocal() else arrayListOf(context.getPrivateContactSource())
        val visible=sources.filter { it.getFullIdentifier() !in policy.ignored }
        val sourceIds=visible.mapTo(hashSetOf()) { it.getFullIdentifier() }
        val visibleNames=visible.map { it.name }
        val revisions=linkedMapOf<ListIdentity,ContactRevision>()
        val byId=sortedMapOf<Int,Contact>()
        val groupCatalog=ArrayList<Group>()
        if(policy.read) {
            val titles=hashSetOf<String>()
            val cols=arrayOf(Groups._ID,Groups.TITLE,Groups.SYSTEM_ID)
            checkNotNull(context.contentResolver.query(Groups.CONTENT_URI,cols,
                "${Groups.AUTO_ADD}=? AND ${Groups.FAVORITES}=?",arrayOf("0","0"),null,signal)).use { cursor ->
                while(cursor.moveToNext()) {
                    val title=cursor.getString(1) ?: continue
                    if(title in titles && !cursor.isNull(2)) continue
                    groupCatalog.add(Group(cursor.getLong(0),title))
                    titles.add(title)
                }
            }
        }
        groupCatalog.addAll(context.groupsDB.getGroups())
        val groupTitles=groupCatalog.mapNotNull { g -> g.id?.let { it to g.title } }.toMap()

        if(policy.read) {
            val identityProjection=arrayOf(RawContacts._ID,RawContacts.CONTACT_ID,RawContacts.VERSION,
                RawContacts.ACCOUNT_NAME,RawContacts.ACCOUNT_TYPE,RawContacts.DATA_SET)
            checkNotNull(context.contentResolver.query(RawContacts.CONTENT_URI,identityProjection,
                "${RawContacts.DELETED}=0",null,null,signal)).use { cursor ->
                while(cursor.moveToNext()) {
                    val raw=cursor.int(RawContacts._ID)
                    val aggregate=cursor.long(RawContacts.CONTACT_ID).takeIf { it>0 }
                    val account=EditorAccount(cursor.nullText(RawContacts.ACCOUNT_NAME),
                        cursor.nullText(RawContacts.ACCOUNT_TYPE),cursor.nullText(RawContacts.DATA_SET))
                    if(raw>0 && exactSourceAllowed(account,sourceIds,policy.ignored)) {
                        revisions[ListIdentity(raw,false)]=ContactRevision(raw,cursor.long(RawContacts.VERSION),aggregate,account)
                    }
                }
            }

            // Keep Commons' two-name precedence: an organization-only raw row is eligible;
            // a structured name for that raw ID replaces its empty name.
            val projection=arrayOf(Data.RAW_CONTACT_ID,Data.CONTACT_ID,StructuredName.PREFIX,
                StructuredName.GIVEN_NAME,StructuredName.MIDDLE_NAME,StructuredName.FAMILY_NAME,StructuredName.SUFFIX,
                StructuredName.PHOTO_URI,StructuredName.PHOTO_THUMBNAIL_URI,StructuredName.STARRED,StructuredName.CUSTOM_RINGTONE)
            val sort=when {
                policy.sorting and SORT_BY_FIRST_NAME!=0 -> "${StructuredName.GIVEN_NAME} COLLATE NOCASE"
                policy.sorting and SORT_BY_MIDDLE_NAME!=0 -> "${StructuredName.MIDDLE_NAME} COLLATE NOCASE"
                policy.sorting and SORT_BY_SURNAME!=0 -> "${StructuredName.FAMILY_NAME} COLLATE NOCASE"
                policy.sorting and SORT_BY_FULL_NAME!=0 -> StructuredName.DISPLAY_NAME
                else -> Data.RAW_CONTACT_ID
            }
            for(mime in listOf(Organization.CONTENT_ITEM_TYPE,StructuredName.CONTENT_ITEM_TYPE)) {
                checkNotNull(context.contentResolver.query(Data.CONTENT_URI,projection,"${Data.MIMETYPE}=?",arrayOf(mime),sort,signal)).use { cursor ->
                    while(cursor.moveToNext()) {
                        val raw=cursor.int(Data.RAW_CONTACT_ID)
                        val identity=revisions[ListIdentity(raw,false)] ?: continue
                        val aggregate=cursor.int(Data.CONTACT_ID)
                        // No mixed revision/aggregate rows if Android changed the aggregate mid-query.
                        if(aggregate.toLong()!=identity.aggregate) continue
                        val named=mime==StructuredName.CONTENT_ITEM_TYPE
                        byId[raw]=Contact(id=raw,contactId=aggregate,source=identity.account.source,
                            prefix=if(named) cursor.text(StructuredName.PREFIX) else "",
                            firstName=if(named) cursor.text(StructuredName.GIVEN_NAME) else "",
                            middleName=if(named) cursor.text(StructuredName.MIDDLE_NAME) else "",
                            surname=if(named) cursor.text(StructuredName.FAMILY_NAME) else "",
                            suffix=if(named) cursor.text(StructuredName.SUFFIX) else "",
                            photoUri=cursor.text(StructuredName.PHOTO_URI),
                            thumbnailUri=cursor.text(StructuredName.PHOTO_THUMBNAIL_URI),
                            starred=cursor.int(StructuredName.STARRED),mimetype=mime,
                            ringtone=cursor.nullText(StructuredName.CUSTOM_RINGTONE))
                    }
                }
            }

            // Only fields used by resting list names, numbers, favorite/merge and group membership.
            // All expensive non-list field families remain in the authoritative detail/search path.
            val listKinds=arrayOf(Phone.CONTENT_ITEM_TYPE,Email.CONTENT_ITEM_TYPE,Organization.CONTENT_ITEM_TYPE,
                Nickname.CONTENT_ITEM_TYPE,GroupMembership.CONTENT_ITEM_TYPE)
            val kinds=if(full) listKinds+arrayOf(StructuredPostal.CONTENT_ITEM_TYPE,Im.CONTENT_ITEM_TYPE,Event.CONTENT_ITEM_TYPE,
                Note.CONTENT_ITEM_TYPE,Website.CONTENT_ITEM_TYPE) else listKinds
            val initialProjection=arrayOf(Data.RAW_CONTACT_ID,Data.MIMETYPE,Data.IS_PRIMARY,Data.DATA1,Data.DATA2,Data.DATA3,Data.DATA4)
            val projectionDetails=if(full) initialProjection+arrayOf(Data.DATA5,Data.DATA6,Data.DATA7,Data.DATA8,Data.DATA9,Data.DATA10) else initialProjection
            val details=ArrayList<LocalContactSource.DetailRow>()
            checkNotNull(context.contentResolver.query(Data.CONTENT_URI,projectionDetails,
                "${Data.MIMETYPE} IN (${kinds.joinToString(",") { "?" }})",kinds,Data._ID,signal)).use { cursor ->
                while(cursor.moveToNext()) {
                    val raw=cursor.getInt(0)
                    if(raw in byId) details.add(LocalContactSource.DetailRow(raw,cursor.getString(1),cursor.getInt(2)!=0,
                        (3 until projectionDetails.size).map { cursor.getString(it) }))
                }
            }
            LocalContactSource.fillDetails(byId.values.toList(),details,groupTitles) { it.normalizePhoneNumber() }
            // Commons stores group membership by aggregate and attaches it to the first raw
            // record. The local-source correction also retains its own raw membership.
            val grouped=byId.values.groupBy { it.contactId }
            grouped.values.forEach { same ->
                val memberships=same.flatMap { it.groups }.distinctBy { it.id }
                val first=same.firstOrNull()
                if(first!=null && memberships.isNotEmpty()) first.groups=ArrayList(memberships)
                same.drop(1).filter { it.source.isNotEmpty() }.forEach { it.groups=arrayListOf() }
            }
        }

        val rows=ArrayList(byId.values)
        if(SMT_PRIVATE in sourceIds) {
            // The pinned Room schema is used read-only. No SELECT *, photo BLOB, or photo decode.
            val db=ContactsDatabase.getInstance(context.applicationContext).openHelper.readableDatabase
            val converters=Converters()
            val contentColumns="id,prefix,first_name,middle_name,surname,suffix,nickname,photo_uri,phone_numbers,emails,starred,groups,company,job_position,ringtone"
            val columns=if(full) "$contentColumns,events,addresses,notes,websites,ims" else contentColumns
            db.query("SELECT $columns FROM contacts").use { cursor ->
                while(cursor.moveToNext()) {
                    val id=cursor.int("id")
                    if(id<=0 || id==FIRST_CONTACT_ID && cursor.text("first_name").isEmpty() &&
                        cursor.text("surname").isEmpty() && cursor.text("phone_numbers")=="[]") continue
                    val memberships=converters.jsonToLongList(cursor.text("groups"))
                    rows.add(Contact(id=id,contactId=id,source=SMT_PRIVATE,
                        prefix=cursor.text("prefix"),firstName=cursor.text("first_name"),middleName=cursor.text("middle_name"),
                        surname=cursor.text("surname"),suffix=cursor.text("suffix"),nickname=cursor.text("nickname"),
                        photoUri=cursor.text("photo_uri"),phoneNumbers=converters.jsonToPhoneNumberList(cursor.text("phone_numbers")),
                        emails=converters.jsonToEmailList(cursor.text("emails")),starred=cursor.int("starred"),
                        groups=groupCatalog.filter { it.id?.let { id -> id in memberships }==true }.mapTo(ArrayList()) { it.copy() },
                        organization=org.fossify.commons.models.contacts.Organization(cursor.text("company"),cursor.text("job_position")),
                        ringtone=cursor.nullText("ringtone"),
                        events=if(full) converters.jsonToEventList(cursor.text("events")) else arrayListOf(),
                        addresses=if(full) converters.jsonToAddressList(cursor.text("addresses")) else arrayListOf(),
                        notes=if(full) cursor.text("notes") else "",
                        websites=if(full) converters.jsonToStringList(cursor.text("websites")) else arrayListOf(),
                        IMs=if(full) converters.jsonToIMsList(cursor.text("ims")) else arrayListOf()))
                }
            }
        }
        // Never collapse a system and private raw ID into one record. Ordering retains names and
        // Commons merge behavior, while all action resolution preserves the namespace.
        val ordered=ListOrdering.ordered(rows,policy)
        val favorites=ListOrdering.favorites(ordered,policy)
        val counted=groupCatalog.map { it.copy() }.toMutableList()
        val groupById=counted.asReversed().associateBy { it.id }
        ordered.forEach { c -> c.groups.forEach { g->groupById[g.id]?.addContact() } }
        val groups=counted.sortedBy { it.title.lowercase(policy.locale).normalizeString() }
        val defaultSource=ordered.groupingBy { it.source }.eachCount().maxByOrNull { it.value }?.key.orEmpty()
        val rowsByKey=ordered.associateBy { it.listIdentity() }
        return ListPreview(epoch,policy,full,ordered,visibleNames,revisions.filterKeys { it in rowsByKey },rowsByKey,groups,
            ordered.map { it.getHashWithoutPrivatePhoto() },favorites,favorites.map { it.getHashWithoutPrivatePhoto() },
            defaultSource)
    }
}
