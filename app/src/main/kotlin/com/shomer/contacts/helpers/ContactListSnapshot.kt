package com.shomer.contacts.helpers

import android.Manifest
import android.accounts.Account
import android.accounts.AccountManager
import android.accounts.OnAccountsUpdateListener
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.UserManager
import android.provider.ContactsContract
import androidx.room.InvalidationTracker
import com.shomer.contacts.extensions.config
import org.fossify.commons.databases.ContactsDatabase
import org.fossify.commons.extensions.normalizeString
import org.fossify.commons.helpers.*
import org.fossify.commons.models.contacts.Contact
import org.fossify.commons.models.contacts.Group
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** An exact source and presentation policy, not simply a time-to-live for provider rows. */
internal data class ListPolicy(
    val read: Boolean, val accounts: Boolean, val unlocked: Boolean, val ignored: Set<String>,
    val sorting: Int, val surnameFirst: Boolean, val numbersOnly: Boolean, val merge: Boolean,
    val favoritesOrder: String, val customFavorites: Boolean, val locale: Locale,
) {
    companion object {
        fun capture(context: Context): ListPolicy {
            val c = context.config
            return ListPolicy(
                context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED,
                context.checkSelfPermission(Manifest.permission.GET_ACCOUNTS) == PackageManager.PERMISSION_GRANTED,
                context.getSystemService(UserManager::class.java)?.isUserUnlocked == true,
                c.ignoredContactSources.toSet(), c.sorting, c.startNameWithSurname,
                c.showOnlyContactsWithNumbers, c.mergeDuplicateContacts, c.favoritesContactsOrder.orEmpty(),
                c.isCustomOrderSelected, Locale.getDefault()
            )
        }
    }
}

internal data class ListIdentity(val rawId: Int, val privateStore: Boolean)
internal fun Contact.listIdentity() = ListIdentity(id, isPrivate())

/** These rows never contain decoded private picture data. All details/actions must be resolved separately. */
internal data class ListPreview(
    val epoch: Long,
    val policy: ListPolicy,
    val full: Boolean,
    val rows: ArrayList<Contact>,
    val sources: List<String>,
    val revisions: Map<ListIdentity, ContactRevision>,
    val rowsByIdentity: Map<ListIdentity,Contact>,
    val groups: List<Group>,
    val contactsSignature: List<Int>,
    val favorites: List<Contact>,
    val favoritesSignature: List<Int>,
    val suggestedSource: String,
    private val sharedSearchIndex: ContactSearchIndex? = null,
) {
    val searchIndex by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        sharedSearchIndex ?: ContactSearchIndex(rows) { ListOrdering.name(it, policy.surnameFirst) }
    }

    // External Android pickers filter the existing exact rows rather than
    // rebuilding or querying the phonebook. Never expose hidden private rows.
    fun subset(allowed: (Contact) -> Boolean): ListPreview {
        val visible=rows.filterTo(ArrayList(),allowed)
        val chosen=favorites.filter(allowed)
        val signatures=rows.indices.associate { rows[it].listIdentity() to contactsSignature[it] }
        val identities=visible.associateBy { it.listIdentity() }
        return copy(rows=visible, rowsByIdentity=identities,
            revisions=revisions.filterKeys { it in identities },
            contactsSignature=visible.map { signatures.getValue(it.listIdentity()) },
            favorites=chosen, favoritesSignature=chosen.map { signatures.getValue(it.listIdentity()) },
            sharedSearchIndex=if(full) searchIndex else null)
    }

    /** Bound retained memory, including the full search fields and their prepared keys. */
    fun retainable(): Boolean = rows.size <= 5000 && groups.size <= 1500 && sources.size <= 500 &&
        rows.sumOf { row ->
        row.firstName.length.toLong() + row.middleName.length + row.surname.length + row.prefix.length + row.suffix.length +
            row.nickname.length + row.photoUri.length + row.thumbnailUri.length + row.source.length +
            row.phoneNumbers.sumOf { it.value.length.toLong() + it.normalizedNumber.length + it.label.length } +
            row.emails.sumOf { it.value.length.toLong() + it.label.length } +
            row.addresses.sumOf { a -> a.value.length.toLong()*2 + a.label.length + a.country.length + a.region.length +
                a.city.length + a.postcode.length + a.pobox.length + a.street.length + a.neighborhood.length } +
            row.events.sumOf { it.value.length.toLong() } +
            row.IMs.sumOf { it.value.length.toLong()+it.label.length } + row.notes.length.toLong() * 2 +
            row.websites.sumOf { it.length.toLong() } +
            row.groups.sumOf { it.title.length.toLong() } + row.organization.company.length + row.organization.jobPosition.length
    } <= 1_500_000
}

/** Independently testable conservative warm admission: never reuse a dirty or incompatible source snapshot. */
internal class WarmListState<T> {
    private data class Item<T>(val epoch: Long, val policy: ListPolicy, val storedAt: Long, val value: T)
    private var item: Item<T>? = null
    @Synchronized fun store(epoch: Long, policy: ListPolicy, now: Long, value: T) { item = Item(epoch,policy,now,value) }
    @Synchronized fun get(epoch: Long, policy: ListPolicy, now: Long, active: Boolean = false): T? {
        val saved = item ?: return null
        return if (saved.epoch == epoch && saved.policy == policy && policy.unlocked &&
            now >= saved.storedAt && (active || now - saved.storedAt < 120_000L)) saved.value else { item=null; null }
    }
    @Synchronized fun expire(epoch:Long,now:Long) {
        item?.let { if(it.epoch==epoch && now-it.storedAt>=120_000L) item=null }
    }
    @Synchronized fun clear() { item = null }
}

/** Sort/filter/duplicate rules matching the pinned Commons 6.1.6 implementation, without its global sort state. */
internal object ListOrdering {
    fun name(c: Contact, surnameFirst: Boolean): String {
        val firstMiddle = "${c.firstName} ${c.middleName}".trim()
        val first = if (surnameFirst) {
            if (c.surname.isNotEmpty() && firstMiddle.isNotEmpty()) "${c.surname}," else c.surname
        } else firstMiddle
        val last = if (surnameFirst) firstMiddle else c.surname
        val suffix = if (c.suffix.isEmpty()) "" else ", ${c.suffix}"
        return listOf(c.prefix, first, "$last$suffix").filter(String::isNotBlank).joinToString(" ").ifBlank {
            c.getFullCompany().ifBlank { c.emails.firstOrNull()?.value?.trim().orEmpty().ifBlank {
                c.phoneNumbers.firstOrNull()?.normalizedNumber.orEmpty()
            } }
        }
    }

    fun mergeKey(c: Contact, p: ListPolicy) = name(c, p.surnameFirst).lowercase(p.locale)
    // Commons getStringToCompare() makes this copy with every non-name field blank except mimetype.
    // Length decides a duplicate representative; retaining the exact copy shape preserves ties.
    private fun mergeWeight(c: Contact,p: ListPolicy): Int = c.copy(
        id=0,prefix="",firstName=mergeKey(c,p),middleName="",surname="",suffix="",nickname="",photoUri="",
        phoneNumbers=arrayListOf(),emails=arrayListOf(),addresses=arrayListOf(),events=arrayListOf(),source="",
        starred=0,contactId=0,thumbnailUri="",photo=null,notes="",groups=arrayListOf(),websites=arrayListOf(),
        organization=org.fossify.commons.models.contacts.Organization("",""),IMs=arrayListOf(),ringtone=""
    ).toString().length

    private data class Key(val row: Contact, val display: String, val primary: String)
    fun ordered(rows: List<Contact>, p: ListPolicy): ArrayList<Contact> {
        val allowed = rows.filter { !p.numbersOnly || it.phoneNumbers.isNotEmpty() }
        val groupMap = HashMap<Pair<Int,Boolean>,ArrayList<Group>>()
        allowed.forEach { if (it.groups.isNotEmpty()) groupMap.putIfAbsent(it.contactId to it.isPrivate(),it.groups) }
        val retained = if (p.merge) allowed.groupBy { mergeKey(it,p) }.values.map { same ->
            val selected = same.maxByOrNull { mergeWeight(it,p) }!!
            if (selected.groups.isEmpty()) groupMap[selected.contactId to selected.isPrivate()]?.let { selected.copy(groups=ArrayList(it)) } ?: selected else selected
        } else allowed
        val keys=retained.map { c ->
            val display=name(c,p.surnameFirst)
            var primary=when {
                p.sorting and SORT_BY_FIRST_NAME!=0 -> c.firstName.normalizeString()
                p.sorting and SORT_BY_MIDDLE_NAME!=0 -> c.middleName.normalizeString()
                p.sorting and SORT_BY_SURNAME!=0 -> c.surname.normalizeString()
                p.sorting and SORT_BY_FULL_NAME!=0 -> display.normalizeString()
                else -> ""
            }
            if(primary.isEmpty() && c.firstName.isEmpty() && c.middleName.isEmpty() && c.surname.isEmpty())
                primary=c.getFullCompany().takeIf(String::isNotEmpty)?.normalizeString() ?: c.emails.firstOrNull()?.value.orEmpty()
            Key(c,display,primary)
        }
        val byName=p.sorting and (SORT_BY_FIRST_NAME or SORT_BY_MIDDLE_NAME or SORT_BY_SURNAME or SORT_BY_FULL_NAME)!=0
        val descending=p.sorting and SORT_DESCENDING!=0
        return keys.sortedWith { a,b ->
            val x=a.primary; val y=b.primary
            val order=if(!byName) a.row.id.compareTo(b.row.id) else when {
                x.firstOrNull()?.isLetter()==true && y.firstOrNull()?.isLetter()==false -> -1
                x.firstOrNull()?.isLetter()==false && y.firstOrNull()?.isLetter()==true -> 1
                x.isEmpty() && y.isNotEmpty() -> 1
                x.isNotEmpty() && y.isEmpty() -> -1
                x.equals(y,true) -> a.display.compareTo(b.display,true)
                else -> x.compareTo(y,true)
            }
            if(descending) -order else order
        }.mapTo(ArrayList()) { it.row }
    }

    fun favorites(rows: List<Contact>, p: ListPolicy): List<Contact> {
        val selected=rows.filter { it.starred==1 }
        if(!p.customFavorites || p.favoritesOrder.isEmpty()) return selected
        val order=Converters().jsonToStringList(p.favoritesOrder).withIndex().associate { it.value to it.index }
        val unique=selected.groupingBy { it.id }.eachCount()
        return selected.sortedBy { row ->
            order[(if(row.isPrivate()) "private:" else "system:")+row.id] ?:
            (if(unique[row.id]==1) order[row.id.toString()] else null) ?: Int.MAX_VALUE
        }
    }
}

/** Process-lifetime invalidation only. Never loads contacts as a side effect of a worker/provider/boot launch. */
internal class ContactListRepository(private val app: Application) {
    private val main=Handler(Looper.getMainLooper())
    private val epoch=AtomicLong()
    private val cache=WarmListState<ListPreview>()
    private val completeCache=WarmListState<ListPreview>()
    private data class DetailTicket(val token: Long, val epoch: Long, val policy: ListPolicy, val at: Long, val row: Contact)
    private var detailTicket: DetailTicket? = null
    private var detailSequence = 0L

    fun offerVerifiedDetail(row: Contact, snapshot: ListPreview): Long {
        val ticket=DetailTicket(++detailSequence,snapshot.epoch,snapshot.policy,SystemClock.elapsedRealtime(),row)
        detailTicket=ticket
        main.postDelayed({ if(detailTicket===ticket) detailTicket=null }, 1500L)
        return ticket.token
    }
    fun takeVerifiedDetail(token: Long, raw: Int, privateStore: Boolean): Contact? {
        val ticket=detailTicket ?: return null
        if(ticket.token!=token) return null
        detailTicket=null
        val age=SystemClock.elapsedRealtime()-ticket.at
        return ticket.row.takeIf { ticket.epoch==epoch.get() && ticket.policy==ListPolicy.capture(app) &&
            age in 0L..1500L && it.id==raw && it.isPrivate()==privateStore }
    }
    private val reader=Executors.newSingleThreadExecutor()
    // Only the latest waiting screen is kept; do not queue private snapshots for abandoned activities.
    private var reading=false
    private var eligible=java.lang.ref.WeakReference<ListPreview>(null)
    private data class WaitingRead(val run: () -> Unit, val discard: () -> Unit)
    private var waiting: WaitingRead?=null
    private var observersInstalled=false
    private var accountListenerInstalled=false
    @Volatile private var roomInstalled=false
    private var observerSafe=false
    private var accountSafe=false
    private var lastProviderDiagnosticAt=-1L
    private val observer=object:ContentObserver(main) {
        override fun onChange(selfChange:Boolean) {
            invalidate()
            // Debug QA distinguishes real provider notification from a viewport
            // that simply preserved its old scroll anchor. Coalesce a burst
            // without delaying or suppressing any actual invalidation.
            if(com.shomer.contacts.BuildConfig.DEBUG) {
                val now=SystemClock.elapsedRealtime()
                if(lastProviderDiagnosticAt<0 || now-lastProviderDiagnosticAt>=100L) {
                    lastProviderDiagnosticAt=now
                    android.util.Log.d("ContactListTiming","provider_invalidated=true")
                }
            }
        }
    }
    private val accountsListener=OnAccountsUpdateListener { invalidate(hard=true) }
    private val roomObserver=object:InvalidationTracker.Observer("contacts","groups") {
        override fun onInvalidated(tables:Set<String>) { invalidate(); ContactsChanges.notifyCompanion(app) }
    }
    private val dirtyCallbacks=linkedSetOf<(Boolean) -> Unit>()
    private val actionPool=java.util.concurrent.ThreadPoolExecutor(1,1,15L,java.util.concurrent.TimeUnit.SECONDS,
        java.util.concurrent.ArrayBlockingQueue(2),java.util.concurrent.ThreadPoolExecutor.AbortPolicy()).apply { allowCoreThreadTimeOut(true) }
    private val canceller=java.util.concurrent.ThreadPoolExecutor(0,1,15L,java.util.concurrent.TimeUnit.SECONDS,
        java.util.concurrent.SynchronousQueue(),java.util.concurrent.ThreadPoolExecutor.DiscardPolicy())
    private val thumbnails=java.util.concurrent.ThreadPoolExecutor(1,1,15L,java.util.concurrent.TimeUnit.SECONDS,
        java.util.concurrent.ArrayBlockingQueue(6),java.util.concurrent.ThreadPoolExecutor.AbortPolicy()).apply { allowCoreThreadTimeOut(true) }
    fun generation()=epoch.get()
    fun current(snapshot:ListPreview)=snapshot.epoch==epoch.get() && snapshot.policy==ListPolicy.capture(app)

    /** Same security/identity checks formerly exclusive to the main list. This
     * runs on the action worker, and never turns a preview row into write data. */
    fun resolveRows(snapshot:ListPreview,shown:List<Contact>):ArrayList<Contact>? = runCatching {
        check(current(snapshot))
        val helper=ContactsHelper(app)
        val writer=AtomicContactWrites(app)
        shown.mapTo(ArrayList()) { visual ->
            val key=visual.listIdentity()
            check(snapshot.rowsByIdentity[key]===visual)
            val expected=snapshot.revisions[key]
            if(!key.privateStore) check(expected!=null && writer.revision(key.rawId)==expected)
            val contact=checkNotNull(helper.getContactWithId(key.rawId,key.privateStore))
            fun phones(c:Contact)=c.phoneNumbers.groupingBy { it }.eachCount()
            check(contact.listIdentity()==key && contact.source==visual.source &&
                ListOrdering.name(contact,snapshot.policy.surnameFirst)==ListOrdering.name(visual,snapshot.policy.surnameFirst) &&
                contact.starred==visual.starred && phones(contact)==phones(visual))
            if(!key.privateStore) check(writer.revision(key.rawId)==expected)
            contact
        }.also { check(current(snapshot)) }
    }.getOrNull()
    fun subscribe(callback:(Boolean)->Unit) { dirtyCallbacks.add(callback) }
    fun unsubscribe(callback:(Boolean)->Unit) {
        dirtyCallbacks.remove(callback)
        // Complete search keys can remain while a list screen exists, but not
        // indefinitely after the last list is closed.
        if (dirtyCallbacks.isEmpty()) {
            val token=epoch.get()
            completeCache.expire(token,SystemClock.elapsedRealtime())
            main.postDelayed({ if(dirtyCallbacks.isEmpty()) completeCache.expire(token,SystemClock.elapsedRealtime()) },120_000L)
        }
    }
    fun invalidate(notify:Boolean=true,hard:Boolean=false) {
        epoch.incrementAndGet(); cache.clear(); completeCache.clear()
        main.post { if(detailTicket?.epoch!=epoch.get()) detailTicket=null }
        if(notify) main.post { dirtyCallbacks.toList().forEach { it(hard) } }
    }
    fun runAction(work:()->Unit):Boolean = try { actionPool.execute { work() }; true } catch(_:java.util.concurrent.RejectedExecutionException) { false }
    fun loadPrivateThumbnail(rawId:Int, expected:Long, deliver:(android.graphics.Bitmap)->Unit) {
        try {
            thumbnails.execute {
                if(expected!=epoch.get()) return@execute
                val bitmap=runCatching {
                    val db=ContactsDatabase.getInstance(app).openHelper.readableDatabase
                    // A single visible row, bounded compressed input and subsampled decode.
                    val bytes=db.query("SELECT photo FROM contacts WHERE id=? AND length(photo)<=2097152",arrayOf(rawId.toString())).use {
                        if(it.moveToFirst() && !it.isNull(0)) it.getBlob(0) else null
                    } ?: return@runCatching null
                    val bounds=android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds=true }
                    android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
                    if(bounds.outWidth<=0 || bounds.outHeight<=0) return@runCatching null
                    var sample=1
                    while(maxOf(bounds.outWidth,bounds.outHeight)/sample>128) sample*=2
                    val opts=android.graphics.BitmapFactory.Options().apply { inSampleSize=sample }
                    android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)
                }.getOrNull()
                if(bitmap!=null) main.post { if(expected==epoch.get()) deliver(bitmap) else bitmap.recycle() }
            }
        } catch(_:java.util.concurrent.RejectedExecutionException) { /* Initials remain visible; no thumbnail queue growth. */ }
    }
    fun trim() { cache.clear(); completeCache.clear(); eligible.clear(); detailTicket=null }
    private fun hold(snapshot:ListPreview) {
        val now=SystemClock.elapsedRealtime()
        val selected=if(snapshot.full) completeCache else cache
        selected.store(snapshot.epoch,snapshot.policy,now,snapshot)
        val token=snapshot.epoch
        val isFull=snapshot.full
        main.postDelayed({
            if (!isFull || dirtyCallbacks.isEmpty()) selected.expire(token,SystemClock.elapsedRealtime())
        },120_000L)
    }
    fun retainOnLeave(snapshot:ListPreview?) {
        if(snapshot!=null && eligible.get()===snapshot && snapshot.epoch==epoch.get() &&
            snapshot.policy==ListPolicy.capture(app) && safeWarm(snapshot.policy)) hold(snapshot)
    }

    /** Call only from the foreground list following its permission decisions. */
    fun prepare(p:ListPolicy) {
        if(p.read && !observersInstalled) {
            observerSafe=runCatching {
                app.contentResolver.registerContentObserver(ContactsContract.AUTHORITY_URI,true,observer); true
            }.getOrDefault(false)
            observersInstalled=observerSafe
        }
        if(!p.read && observersInstalled) {
            runCatching { app.contentResolver.unregisterContentObserver(observer) }
            observersInstalled=false; observerSafe=false; invalidate(hard=true)
        }
        if(p.accounts && !accountListenerInstalled) {
            accountSafe=runCatching {
                AccountManager.get(app).addOnAccountsUpdatedListener(accountsListener,main,false); true
            }.getOrDefault(false)
            accountListenerInstalled=accountSafe
        }
        if(!p.accounts && accountListenerInstalled) {
            runCatching { AccountManager.get(app).removeOnAccountsUpdatedListener(accountsListener) }
            accountListenerInstalled=false; accountSafe=false; invalidate(hard=true)
        }
    }
    private fun safeWarm(p:ListPolicy)=(!p.read || (observerSafe && p.accounts && accountSafe))
    fun warm(p:ListPolicy, full:Boolean=false):ListPreview? {
        if(!safeWarm(p)) return null
        val now=SystemClock.elapsedRealtime()
        return completeCache.get(epoch.get(),p,now,dirtyCallbacks.isNotEmpty()) ?:
            if(full) null else cache.get(epoch.get(),p,now)
    }

    /** Start the full search index behind the first visible list, without republishing its rows. */
    fun prewarm(p:ListPolicy) {
        if(!reading && safeWarm(p) && warm(p,true)==null) read(p,true) {
            if(it!=null && warm(p,true)===it) android.util.Log.d("ContactListTiming","search_index_prewarmed=true")
        }
    }

    fun read(p:ListPolicy, full:Boolean=false, deliver:(ListPreview?)->Unit) {
        val work = work@{
            // A request queued while prewarming can consume that exact completed
            // snapshot instead of issuing another provider scan.
            warm(p,full)?.let {
                if(full && it.full) android.util.Log.d("ContactListTiming","search_index_warm=true")
                deliver(it)
                return@work
            }
            val token=epoch.get()
            reading=true
            val signal=android.os.CancellationSignal()
            val watchdog=Runnable { canceller.execute { runCatching { signal.cancel() } } }
            main.postDelayed(watchdog,9_500L)
            reader.execute {
                val start=SystemClock.elapsedRealtime()
                val result=runCatching {
                    if(!roomInstalled && p.unlocked) {
                        ContactsDatabase.getInstance(app).invalidationTracker.addObserver(roomObserver)
                        roomInstalled=true
                    }
                    check(token==epoch.get() && p.unlocked)
                    FastListReader.read(app,p,token,full,signal).also { if(full) it.searchIndex }
                }.getOrNull()
                val retain=result?.retainable()==true
                main.post {
                    main.removeCallbacks(watchdog)
                    reading=false
                    val valid=result?.takeIf { it.epoch==epoch.get() && it.policy==ListPolicy.capture(app) }
                    if(valid!=null && retain && roomInstalled && safeWarm(p)) {
                        eligible=java.lang.ref.WeakReference(valid)
                        hold(valid)
                    }
                    android.util.Log.d("ContactListTiming","preview_ms=${SystemClock.elapsedRealtime()-start} ready=${valid!=null}")
                    val next=waiting; waiting=null; next?.run?.invoke()
                    deliver(valid)
                }
            }
        }
        if(reading) {
            // A newly foregrounded surface supersedes an abandoned waiting
            // request; release that screen's local refresh gate as well.
            val previous=waiting
            waiting=WaitingRead(work) { deliver(null) }
            previous?.let { discarded -> main.post { discarded.discard() } }
        } else work()
    }
}
