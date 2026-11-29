package com.example.rfidpaymentsys.viewmodel

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.rfidpaymentsys.data.entity.*
import com.example.rfidpaymentsys.AppConfig
import com.example.rfidpaymentsys.data.local.SessionStore
import com.example.rfidpaymentsys.data.model.SupportKind
import com.example.rfidpaymentsys.data.model.FareNotice
import com.example.rfidpaymentsys.data.model.FareRequest
import com.example.rfidpaymentsys.data.model.SupportMessage
import com.example.rfidpaymentsys.data.model.SupportThread
import com.example.rfidpaymentsys.data.model.cardThreadId
import com.example.rfidpaymentsys.data.model.TopUpRequest
import com.example.rfidpaymentsys.data.model.LoaderGcash
import com.example.rfidpaymentsys.data.model.PayoutRequest
import com.example.rfidpaymentsys.data.model.DiscountRequest
import com.example.rfidpaymentsys.data.model.DISCOUNT_PENDING_NOTICE
import com.example.rfidpaymentsys.util.IdPhoto
import com.example.rfidpaymentsys.data.model.Reconciliation
import com.example.rfidpaymentsys.util.InputValidation
import com.example.rfidpaymentsys.data.remote.RealtimeDatabaseManager
import com.example.rfidpaymentsys.data.repository.UserRepository
import com.example.rfidpaymentsys.navigation.Screen
import com.example.rfidpaymentsys.security.SecurityUtils
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.*
import kotlin.time.Duration.Companion.milliseconds

enum class UserRole {
    NONE, ADMIN, OPERATOR, CLIENT, LOADER
}

class MainViewModel(
    private val repository: UserRepository,
    private val realtimeManager: RealtimeDatabaseManager = RealtimeDatabaseManager(),
    private val sessionStore: SessionStore? = null,
) : ViewModel() {
    
    var onResponseToArduino: ((String) -> Unit)? = null

    /** True while the app is on screen (set by MainActivity); the low-balance reminder is only for when it is not. */
    var appInForeground: Boolean = true
    var onConnectRequested: (() -> Unit)? = null
    var onPlaySound: ((SoundType) -> Unit)? = null

    enum class SoundType {
        SCAN, SUCCESS, ERROR
    }


    // Fare rates (set by admin, stored in Firebase). Defaults are used until the first sync.
    var regularFare by mutableStateOf(15.0)
    var studentFare by mutableStateOf(12.0)
    var fareUpdatedBy by mutableStateOf("")
    var fareUpdatedAt by mutableStateOf(0L)
    var fareRequests by mutableStateOf<List<FareRequest>>(emptyList())

    // Latest fare change (with the reason). Clients see it once after logging in.
    var fareNotice by mutableStateOf<FareNotice?>(null)
    private var seenFareNoticeAt by mutableStateOf(0L)

    /** A fare change this client has not seen yet (and that happened after they registered). */
    val pendingFareNotice: FareNotice?
        get() {
            val notice = fareNotice ?: return null
            val me = currentUser ?: return null
            if (currentUserRole != UserRole.CLIENT) return null
            return if (notice.changedAt > maxOf(seenFareNoticeAt, me.registrationDate)) notice else null
        }

    fun dismissFareNotice() {
        val notice = fareNotice ?: return
        currentUser?.let { sessionStore?.saveSeenFareNotice(it.userID, notice.changedAt) }
        seenFareNoticeAt = notice.changedAt
    }
    private var lastCloudUserIds: Set<String> = emptySet()

    // Support chat (client <-> admin)
    var supportThreads by mutableStateOf<List<SupportThread>>(emptyList())
    var supportMessages by mutableStateOf<List<SupportMessage>>(emptyList())
    var openChatClientId by mutableStateOf<String?>(null)

    // True when this device keeps the user signed in ("Remember me")
    var isSessionRemembered by mutableStateOf(false)

    // Banner shown right after login
    var welcomeMessage by mutableStateOf<String?>(null)

    // Cards tapped outside the operator terminal (registration page and card scanner)
    var cardLookup by mutableStateOf<CardLookup?>(null)
    var startInRegistration by mutableStateOf(false)

    // Operator applications and password-recovery requests
    var operatorApplicationNotice by mutableStateOf<String?>(null)
    var forgotThreadId by mutableStateOf<String?>(null)
    var forgotError by mutableStateOf<String?>(null)
    private var forgotUid = ""
    private var forgotEmail = ""
    private var forgotDisplayName = ""

    // The signed-in client's transactions as stored in the cloud (includes rides paid at an operator's phone)
    private var cloudTransactions by mutableStateOf<List<Transaction>>(emptyList())
    private var transactionsDisposer: (() -> Unit)? = null

    // Guards against attaching the Firebase listeners more than once. The
    // anonymous sign-in in RFIDPaymentApp is asynchronous, so we cannot
    // assume auth is ready the instant this ViewModel is constructed —
    // attaching a listener before auth completes gets it permanently
    // rejected with "permission denied" by our auth-required database
    // rules, and Firebase does NOT automatically retry it once auth
    // finishes. We wait for a confirmed signed-in user before attaching.
    private var firebaseListenersStarted = false

    private fun startFirebaseListenersWhenReady() {
        val auth = com.google.firebase.auth.FirebaseAuth.getInstance()

        fun attachListeners() {
            if (firebaseListenersStarted) return
            firebaseListenersStarted = true
            attachFirebaseListeners()
        }

        if (auth.currentUser != null) {
            // Already signed in (common case: app was already open once).
            attachListeners()
        } else {
            // Not signed in yet — wait for RFIDPaymentApp's anonymous
            // sign-in to complete, then attach.
            auth.addAuthStateListener { firebaseAuth ->
                if (firebaseAuth.currentUser != null) {
                    attachListeners()
                }
            }
        }
    }

    private fun attachFirebaseListeners() {
        realtimeManager.listenToUsers { cloudUsers ->
            viewModelScope.launch {
                repository.syncUsers(cloudUsers)
                // Keep the logged-in user (and their balance) fresh when it changes elsewhere,
                // and sign out if their account was deleted.
                val cloudIds = cloudUsers.map { it.userID }.toSet()
                val removedIds = lastCloudUserIds - cloudIds
                lastCloudUserIds = cloudIds
                currentUser?.let { me ->
                    val fresh = cloudUsers.find { it.userID == me.userID }
                    if (fresh != null) {
                        currentUser = fresh
                    } else if (me.userID in removedIds) {
                        logout()
                        loginError = "This account was removed."
                    }
                }
                
                if (cloudUsers.none { it.role == "ADMIN" }) {
                    val admin = UserAccount(
                        userID = "ADMIN001", 
                        name = "System Admin", 
                        role = "ADMIN", 
                        password = SecurityUtils.hashPassword("admin123")
                    )
                    realtimeManager.uploadUserAccount(admin)
                }
            }
        }
        
        realtimeManager.listenToCards { cloudCards ->
            viewModelScope.launch {
                repository.syncCards(cloudCards)
                val user = currentUser
                if (user != null && currentUserRole == UserRole.CLIENT) {
                    currentCard = repository.getCardByUserId(user.userID)
                }
            }
        }


        realtimeManager.listenToFareRates { regular, student, updatedBy, updatedAt ->
            regular?.let { regularFare = it }
            student?.let { studentFare = it }
            fareUpdatedBy = updatedBy
            fareUpdatedAt = updatedAt
        }
        realtimeManager.listenToFareNotice { notice -> fareNotice = notice }
        realtimeManager.listenToFareRequests { list -> fareRequests = list }
        realtimeManager.listenToLoaderGcash { loaderGcash = it }
    }

    init {
        startFirebaseListenersWhenReady()
    }

    var isConnected by mutableStateOf(false)
    var scannedUid by mutableStateOf<String?>(null)
    var currentUser by mutableStateOf<UserAccount?>(null)
    var currentCard by mutableStateOf<RfidCard?>(null)
    var scannedUser by mutableStateOf<UserAccount?>(null)
    var paymentStatus by mutableStateOf<String?>(null)
    
    var currentUserRole by mutableStateOf(UserRole.NONE)
    var loginError by mutableStateOf<String?>(null)
    var currentScreen by mutableStateOf(Screen.Splash.route)

    private var isProcessing = false

    var adminStatus by mutableStateOf<String?>(null)
    var scannerStatus by mutableStateOf<String?>(null)
    var showChangePasswordDialog by mutableStateOf(false)

    /** True while the admin still uses the password the app was installed with. */
    var adminUsingDefaultPassword by mutableStateOf(false)
    var showForgotPasswordDialog by mutableStateOf(false)
    var showLogoutDialog by mutableStateOf(false)

    val allUsers: StateFlow<List<UserAccount>> = repository.allUsers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allTransactions: StateFlow<List<Transaction>> = repository.allTransactions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentUsers: StateFlow<List<UserAccount>> = combine(
        repository.allUsers,
        repository.allTransactions,
        snapshotFlow { scannedUser }
    ) { users, transactions, currentScannedUser ->
        val lastTxMap = transactions
            .groupBy { it.userID }
            .mapValues { (_, txList) -> txList.maxOfOrNull { it.timestamp } ?: 0L }

        users.filter { it.userID.isNotBlank() }
            .sortedByDescending { user ->
                val isScanned = currentScannedUser?.userID == user.userID
                val scanBonus = if (isScanned) 1_000_000_000_000_000L else 0L
                val txTime = lastTxMap[user.userID] ?: 0L
                val regTime = user.registrationDate
                maxOf(txTime, regTime) + scanBonus
            }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allAuditLogs: StateFlow<List<AuditLog>> = repository.allAuditLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** The 5 newest transactions for the "Recent activity" list. */
    fun getRecentTransactions(uid: String): Flow<List<Transaction>> =
        getTransactionHistory(uid).map { it.take(5) }

    /**
     * Everything that ever happened on a client's account, newest first: rides, online top-ups,
     * admin top-ups, the starting deposit and older payouts. Combines this phone's records with the
     * cloud copy so rides paid at an operator's phone show up too.
     */
    fun getTransactionHistory(uid: String): Flow<List<Transaction>> =
        combine(repository.getTransactionsForUser(uid), snapshotFlow { cloudTransactions }) { local, cloud ->
            (local + cloud.filter { it.userID == uid })
                .distinctBy { listOf(it.timestamp, it.method, it.amount, it.driverID) }
                .sortedByDescending { it.timestamp }
        }

    private fun watchClientTransactions() {
        transactionsDisposer?.invoke()
        transactionsDisposer = null
        cloudTransactions = emptyList()
        val me = currentUser
        if (currentUserRole == UserRole.CLIENT && me != null) {
            transactionsDisposer = realtimeManager.listenToUserTransactions(me.userID) { cloudTransactions = it }
        }
    }

    private fun stopWatchingClientTransactions() {
        transactionsDisposer?.invoke()
        transactionsDisposer = null
        cloudTransactions = emptyList()
    }

    private fun addAuditLog(action: String, details: String) {
        viewModelScope.launch {
            val log = AuditLog(
                action = action,
                details = details,
                adminUid = currentUser?.userID ?: "SYSTEM"
            )
            repository.insertAuditLog(log)
            realtimeManager.uploadAuditLog(log)
        }
    }

    fun updateConnectionStatus(connected: Boolean) { isConnected = connected }
    fun connectArduino() { onConnectRequested?.invoke() }

    private fun normalizeUid(raw: String): String {
        val upper = raw.uppercase().trim()
        if (upper.contains("FAIL") || upper.contains("ERROR") || upper.contains("TIMEOUT")) return ""

        val cleaned = upper
            .replace("CARD", "").replace("UID", "").replace("ID", "")
            .replace(":", "").replace("-", "").replace(" ", "")
        
        val hexOnly = cleaned.replace(Regex("[^0-9A-F]"), "")
        return if (hexOnly.length >= 4) hexOnly else ""
    }

    // --- FARE RATES ---

    /** Students, PWD and Senior Citizens pay the discounted (student) fare. */
    fun fareFor(passengerType: String): Double =
        if (isDiscountedPassenger(passengerType)) studentFare else regularFare

    private fun validateFares(regular: Double, student: Double): String? = when {
        regular <= 0.0 || student <= 0.0 -> "Fares must be greater than zero."
        regular > 500.0 || student > 500.0 -> "Fares cannot be higher than ₱500."
        student > regular -> "The Students fare cannot be higher than the Regular fare."
        else -> null
    }

    /**
     * Admin sets the fares directly. A reason is required when the fares actually change,
     * because clients are shown it. Returns an error message, or null on success.
     */
    fun updateFareRates(regular: Double, student: Double, reason: String = ""): String? {
        validateFares(regular, student)?.let { return it }
        val changed = regular != regularFare || student != studentFare
        val cleanReason = cleanNoticeText(reason)
        if (changed && cleanReason.isBlank()) return "Please enter the reason for the fare change. Clients will see it."
        val admin = currentUser?.userID ?: "ADMIN"
        if (changed) publishFareNotice(regular, student, cleanReason)
        realtimeManager.uploadFareRates(regular, student, admin)
        regularFare = regular
        studentFare = student
        addAuditLog("FARE_UPDATE", "Regular ₱$regular, Students/PWD/Senior ₱$student" + if (changed) " - $cleanReason" else "")
        return null
    }

    private fun cleanNoticeText(text: String): String =
        text.filter { it == '\n' || !it.isISOControl() }.trim().take(200)

    /** Saves what changed and why, so clients can read it when they log in. */
    private fun publishFareNotice(regular: Double, student: Double, reason: String) {
        realtimeManager.uploadFareNotice(
            FareNotice(
                regular = regular,
                student = student,
                previousRegular = regularFare,
                previousStudent = studentFare,
                reason = reason,
                changedAt = System.currentTimeMillis()
            )
        )
    }

    /** Operator asks the admin to change the fares. Returns an error message, or null on success. */
    fun submitFareRequest(regular: Double, student: Double, reason: String): String? {
        val operator = currentUser
        if (operator == null || currentUserRole != UserRole.OPERATOR) return "Only operators can send requests."
        validateFares(regular, student)?.let { return it }
        if (regular == regularFare && student == studentFare) return "Those are already the current fares."
        if (fareRequests.any { it.operatorId == operator.userID && it.status == "PENDING" }) {
            return "You already have a request waiting for the admin."
        }
        realtimeManager.submitFareRequest(
            FareRequest(
                operatorId = operator.userID,
                operatorName = operator.name,
                proposedRegular = regular,
                proposedStudent = student,
                currentRegular = regularFare,
                currentStudent = studentFare,
                reason = reason.trim()
            )
        )
        addAuditLog("FARE_REQUEST", "${operator.userID} asked for Regular ₱$regular, Students ₱$student")
        return null
    }

    fun approveFareRequest(request: FareRequest): String? {
        validateFares(request.proposedRegular, request.proposedStudent)?.let { return it }
        val admin = currentUser?.userID ?: "ADMIN"
        publishFareNotice(
            request.proposedRegular,
            request.proposedStudent,
            cleanNoticeText(request.reason).ifBlank { "Fare adjustment approved by the admin." }
        )
        realtimeManager.uploadFareRates(request.proposedRegular, request.proposedStudent, admin)
        realtimeManager.updateFareRequestStatus(request.id, "APPROVED", admin)
        regularFare = request.proposedRegular
        studentFare = request.proposedStudent
        addAuditLog("FARE_APPROVED", "${request.operatorId}: Regular ₱${request.proposedRegular}, Students ₱${request.proposedStudent}")
        return null
    }

    fun rejectFareRequest(request: FareRequest) {
        val admin = currentUser?.userID ?: "ADMIN"
        realtimeManager.updateFareRequestStatus(request.id, "REJECTED", admin)
        addAuditLog("FARE_REJECTED", "Request from ${request.operatorId} rejected")
    }

    // --- TOP-UPS: GCash requests (client) and booth loading (loader) ---

    val minTopUp = 20.0
    val maxTopUp = 5000.0

    /** The loader's GCash account that clients pay into (null until the loader sets it). */
    var loaderGcash by mutableStateOf<LoaderGcash?>(null)

    /** Client: their own requests. Loader: every request. Newest first. */
    var topUpRequests by mutableStateOf<List<TopUpRequest>>(emptyList())
    private var topUpsDisposer: (() -> Unit)? = null
    private val handledTopUps = mutableSetOf<String>()

    /** Loader screen state */
    var loaderTarget by mutableStateOf<UserAccount?>(null)
    var loaderStatus by mutableStateOf<String?>(null)
    var loaderBusy by mutableStateOf(false)
    var loaderReceipt by mutableStateOf<String?>(null)

    private fun watchTopUps() {
        topUpsDisposer?.invoke()
        topUpsDisposer = null
        topUpRequests = emptyList()
        val me = currentUser
        topUpsDisposer = when {
            currentUserRole == UserRole.LOADER -> realtimeManager.listenToTopUpRequests { topUpRequests = it }
            currentUserRole == UserRole.CLIENT && me != null ->
                realtimeManager.listenToUserTopUpRequests(me.userID) { topUpRequests = it }
            else -> null
        }
    }

    private fun stopWatchingTopUps() {
        topUpsDisposer?.invoke()
        topUpsDisposer = null
        topUpRequests = emptyList()
    }

    private fun clearLoaderSession() {
        loaderTarget = null
        loaderStatus = null
        loaderReceipt = null
        loaderBusy = false
        handledTopUps.clear()
    }

    /**
     * Client: asks the loader to confirm a GCash payment. Returns an error message, or null when the
     * request was sent (the screen then opens GCash so the client can pay).
     */
    fun submitTopUpRequest(amount: Double, senderNumber: String): String? {
        val client = currentUser
        if (client == null || currentUserRole != UserRole.CLIENT) return "Please log in again."
        if (loaderGcash?.number.isNullOrBlank()) return "GCash top-up is not available yet. Please load at the booth."
        if (amount < minTopUp || amount > maxTopUp) return "Enter an amount from ₱20 to ₱5,000."
        if (!Regex("^09\\d{9}$").matches(senderNumber)) return "Enter the 11-digit GCash number you will pay from (starts with 09)."
        if (topUpRequests.any { it.status == "PENDING" }) return "You already have a top-up being processed."

        realtimeManager.submitTopUpRequest(
            TopUpRequest(userId = client.userID, userName = client.name, amount = amount, senderNumber = senderNumber)
        )
        addAuditLog("TOPUP_REQUEST", "₱$amount via GCash from $senderNumber by ${client.userID}")
        return null
    }

    /** Loader: the GCash payment arrived, so add the amount to the client's balance. */
    fun approveTopUp(request: TopUpRequest) {
        if (currentUserRole != UserRole.LOADER) return
        if (request.status != "PENDING" || !handledTopUps.add(request.id)) return
        val loader = currentUser?.userID ?: "LOADER"
        viewModelScope.launch {
            try {
                // Only the first approval wins, so the balance can never be credited twice
                if (!realtimeManager.decideTopUp(request.id, "APPROVED", loader)) {
                    loaderStatus = "That request was already handled."
                    return@launch
                }
                repository.getUserById(request.userId)?.let { client ->
                    repository.updateUser(client.copy(balance = client.balance + request.amount))
                }
                realtimeManager.updateUserBalance(request.userId, request.amount)

                val tx = Transaction(
                    userID = request.userId,
                    driverID = loader,
                    amount = request.amount,
                    method = "ONLINE_GCASH",
                    status = "COMPLETED"
                )
                val txId = repository.insertTransaction(tx)
                realtimeManager.uploadTransaction(tx.copy(transactionID = txId))
                addAuditLog("TOPUP_APPROVED", "₱${request.amount} GCash top-up for ${request.userId} approved by $loader")
                loaderStatus = "Approved ₱${String.format(Locale.US, "%,.2f", request.amount)} for ${request.userName}"
            } catch (e: Exception) {
                handledTopUps.remove(request.id)
                Log.e("TopUp", "Approve failed", e)
                loaderStatus = "Something went wrong. Please check the request and try again."
            }
        }
    }

    fun rejectTopUp(request: TopUpRequest) {
        if (currentUserRole != UserRole.LOADER) return
        if (request.status != "PENDING" || !handledTopUps.add(request.id)) return
        val loader = currentUser?.userID ?: "LOADER"
        viewModelScope.launch {
            try {
                if (realtimeManager.decideTopUp(request.id, "REJECTED", loader)) {
                    addAuditLog("TOPUP_REJECTED", "₱${request.amount} GCash top-up for ${request.userId} rejected by $loader")
                    loaderStatus = "Request rejected"
                } else {
                    loaderStatus = "That request was already handled."
                }
            } catch (e: Exception) {
                handledTopUps.remove(request.id)
                Log.e("TopUp", "Reject failed", e)
            }
        }
    }

    /** Loader: set the GCash account clients should pay. */
    fun saveLoaderGcash(name: String, number: String): String? {
        val loader = currentUser
        if (loader == null || currentUserRole != UserRole.LOADER) return "Please log in again."
        if (name.isBlank()) return "Enter the name on the GCash account."
        if (!Regex("^09\\d{9}$").matches(number)) return "Enter a valid 11-digit GCash number starting with 09."
        realtimeManager.uploadLoaderGcash(name.trim(), number, loader.userID)
        addAuditLog("LOADER_GCASH_SET", "GCash account set by ${loader.userID}")
        return null
    }

    /** Loader: a card was tapped on the reader at the booth. */
    private fun loaderScan(data: String) {
        val uid = normalizeUid(data)
        if (uid.isBlank()) return
        onPlaySound?.invoke(SoundType.SCAN)
        viewModelScope.launch {
            try {
                var card = repository.getCardById(uid)
                if (card == null) {
                    repository.syncCards(realtimeManager.fetchAllCards())
                    card = repository.getCardById(uid)
                }
                updateLoaderTarget(card?.let { repository.getUserById(it.userID) })
            } catch (e: Exception) {
                Log.e("Loader", "Card lookup failed", e)
                loaderStatus = "Could not read the card. Please try again."
            }
        }
    }

    /** Loader: find a client by typing their UID instead of tapping the card. */
    fun loaderFindClient(idText: String) {
        val id = idText.trim()
        if (id.isBlank()) return
        viewModelScope.launch {
            val user = repository.getUserById(id)
                ?: repository.getCardById(normalizeUid(id))?.let { repository.getUserById(it.userID) }
            updateLoaderTarget(user)
        }
    }

    private fun updateLoaderTarget(user: UserAccount?) {
        loaderReceipt = null
        if (user == null || user.role != "CLIENT") {
            loaderTarget = null
            loaderStatus = "No client account found for this card."
            onPlaySound?.invoke(SoundType.ERROR)
        } else {
            loaderTarget = user
            loaderStatus = null
        }
    }

    fun clearLoaderTarget() {
        loaderTarget = null
        loaderStatus = null
        loaderReceipt = null
    }

    /** Loader: add money to the scanned client's balance (the client paid cash at the booth). */
    fun loaderBoothTopUp(amount: Double) {
        if (loaderBusy) return
        val loader = currentUser
        val target = loaderTarget
        if (loader == null || currentUserRole != UserRole.LOADER || target == null) return
        if (amount < minTopUp || amount > maxTopUp) {
            loaderStatus = "Enter an amount from ₱20 to ₱5,000."
            return
        }
        loaderBusy = true
        viewModelScope.launch {
            try {
                val fresh = repository.getUserById(target.userID)
                if (fresh == null) {
                    loaderStatus = "This account no longer exists."
                    return@launch
                }
                val updated = fresh.copy(balance = fresh.balance + amount)
                repository.updateUser(updated)
                realtimeManager.updateUserBalance(updated.userID, amount)

                val tx = Transaction(
                    userID = updated.userID,
                    driverID = loader.userID,
                    amount = amount,
                    method = "BOOTH_TOPUP",
                    status = "COMPLETED"
                )
                val txId = repository.insertTransaction(tx)
                realtimeManager.uploadTransaction(tx.copy(transactionID = txId))
                addAuditLog("TOPUP_BOOTH", "₱$amount loaded to ${updated.userID} by ${loader.userID}")

                loaderTarget = updated
                loaderStatus = null
                loaderReceipt = "Loaded ₱" + String.format(Locale.US, "%,.2f", amount) +
                    " to ${updated.name}. New balance: ₱" + String.format(Locale.US, "%,.2f", updated.balance)
                onPlaySound?.invoke(SoundType.SUCCESS)
            } catch (e: Exception) {
                Log.e("Loader", "Booth top-up failed", e)
                loaderStatus = "Something went wrong. Please try again."
            } finally {
                loaderBusy = false
            }
        }
    }

    // --- OPERATOR PAYOUTS: operator requests, admin approves, loader pays through GCash ---

    val minPayout = 100.0

    /** Operator: their own payout requests. Admin and loader: all of them. Newest first. */
    var payouts by mutableStateOf<List<PayoutRequest>>(emptyList())
    private var payoutsDisposer: (() -> Unit)? = null
    private val handledPayouts = mutableSetOf<String>()
    private var payoutSubmitting = false
    var payoutMessage by mutableStateOf<String?>(null)

    var reconciliation by mutableStateOf<Reconciliation?>(null)
    var reconciliationBusy by mutableStateOf(false)
    var reconciliationError by mutableStateOf<String?>(null)

    private fun watchPayouts() {
        payoutsDisposer?.invoke()
        payoutsDisposer = null
        payouts = emptyList()
        val me = currentUser
        payoutsDisposer = when {
            currentUserRole == UserRole.ADMIN ->
                realtimeManager.listenToPayouts { payouts = it }
            currentUserRole == UserRole.LOADER -> {
                onLoaderSession?.invoke(true)
                realtimeManager.listenToPayouts { list ->
                    payouts = list
                    onApprovedGcashPayouts?.invoke(list.filter { it.status == "APPROVED" && it.method == "GCASH" })
                }
            }
            currentUserRole == UserRole.OPERATOR && me != null ->
                realtimeManager.listenToOperatorPayouts(me.userID) { payouts = it }
            else -> null
        }
    }

    /** Hooks set by MainActivity so the loader gets a phone notification for GCash payouts to send. */
    var onLoaderSession: ((active: Boolean) -> Unit)? = null
    var onApprovedGcashPayouts: ((List<PayoutRequest>) -> Unit)? = null

    private fun stopWatchingPayouts() {
        if (currentUserRole == UserRole.LOADER) onLoaderSession?.invoke(false)
        payoutsDisposer?.invoke()
        payoutsDisposer = null
        payouts = emptyList()
        payoutMessage = null
        reconciliation = null
        reconciliationError = null
        handledPayouts.clear()
    }

    /** What an operator may ask for now: earnings up to yesterday. Today's fares become payable tomorrow. */
    fun payableFor(balance: Double, operatorId: String): Double {
        val raw = (balance - getDailyProfit(operatorId)).coerceIn(0.0, maxOf(balance, 0.0))
        return Math.floor(raw * 100) / 100
    }

    /**
     * Operator: asks to be paid [amount]. The amount is taken off their balance straight away so it
     * cannot be requested twice, and it comes back if the request is rejected.
     * Returns an error message, or null when the request was sent.
     */
    fun requestPayout(amount: Double, method: String, gcashName: String, gcashNumber: String): String? {
        val operator = currentUser
        if (operator == null || currentUserRole != UserRole.OPERATOR) return "Please log in again."
        val cash = method == "BOOTH"
        val cleanName = gcashName.trim().take(40)
        if (!cash) {
            if (cleanName.length < 2) return "Enter the name on your GCash account."
            if (!Regex("^09\\d{9}$").matches(gcashNumber)) return "Enter a valid 11-digit GCash number starting with 09."
        }
        if (payoutSubmitting || payouts.any { it.status == "PENDING" || it.status == "APPROVED" }) {
            return "You already have a payout in progress."
        }
        if (amount < minPayout) return "The minimum payout is ₱${String.format(Locale.US, "%,.0f", minPayout)}."
        val fresh = allUsers.value.firstOrNull { it.userID == operator.userID } ?: operator
        val payable = payableFor(fresh.balance, fresh.userID)
        if (amount > payable + 0.001) {
            return "You can request up to ₱${String.format(Locale.US, "%,.2f", payable)} right now."
        }
        payoutSubmitting = true
        viewModelScope.launch {
            try {
                val latest = repository.getUserById(operator.userID)
                if (latest == null || amount > latest.balance + 0.001) {
                    payoutMessage = "Your balance changed. Please check it and try again."
                    return@launch
                }
                repository.updateUser(latest.copy(balance = latest.balance - amount))
                realtimeManager.updateUserBalance(latest.userID, -amount)
                realtimeManager.submitPayout(
                    PayoutRequest(
                        operatorId = latest.userID,
                        operatorName = latest.name,
                        amount = amount,
                        method = if (cash) "BOOTH" else "GCASH",
                        gcashName = if (cash) "" else cleanName,
                        gcashNumber = if (cash) "" else gcashNumber
                    )
                )
                addAuditLog(
                    "PAYOUT_REQUEST",
                    "₱$amount payout requested by ${latest.userID} " + if (cash) "in cash at the booth" else "to GCash $cleanName $gcashNumber"
                )
                payoutMessage = if (cash) {
                    "Payout request sent. After the admin approves it, collect your cash from the loader at the booth."
                } else {
                    "Payout request sent. The admin will review it, then the loader sends it to your GCash."
                }
            } catch (e: Exception) {
                Log.e("Payout", "Request failed", e)
                payoutMessage = "Something went wrong. Please try again."
            } finally {
                payoutSubmitting = false
            }
        }
        return null
    }

    /** Admin: the request looks right, so the loader may pay it. */
    fun approvePayout(p: PayoutRequest) {
        val admin = currentUser
        if (currentUserRole != UserRole.ADMIN || admin == null) return
        if (!handledPayouts.add(p.id + ":APPROVED")) return
        viewModelScope.launch {
            try {
                val ok = realtimeManager.advancePayout(
                    p.id, setOf("PENDING"), "APPROVED",
                    mapOf("ApprovedBy" to admin.userID, "ApprovedAt" to System.currentTimeMillis())
                )
                if (ok) {
                    addAuditLog("PAYOUT_APPROVED", "₱${p.amount} payout for ${p.operatorId} approved by ${admin.userID}")
                    payoutMessage = if (p.isCash) {
                        "Approved. The loader will hand ${String.format(Locale.US, "₱%,.2f", p.amount)} in cash to ${p.operatorName}. You will owe the loader that amount."
                    } else {
                        "Approved. The loader can now send ${String.format(Locale.US, "₱%,.2f", p.amount)} to ${p.operatorName}."
                    }
                } else {
                    payoutMessage = "That request was already handled."
                }
            } catch (e: Exception) {
                handledPayouts.remove(p.id + ":APPROVED")
                Log.e("Payout", "Approve failed", e)
                payoutMessage = "Something went wrong. Please try again."
            }
        }
    }

    /** Admin (before it is paid) or loader (cannot pay it): rejects the request and returns the money to the operator. */
    fun rejectPayout(p: PayoutRequest, reason: String) {
        val me = currentUser
        val role = currentUserRole
        if (me == null || (role != UserRole.ADMIN && role != UserRole.LOADER)) return
        val allowedFrom = if (role == UserRole.ADMIN) setOf("PENDING", "APPROVED") else setOf("APPROVED")
        if (!handledPayouts.add(p.id + ":REJECTED")) return
        val who = if (role == UserRole.ADMIN) "Admin" else "Loader"
        val note = who + ": " + reason.trim().take(120).ifBlank { "Rejected" }
        viewModelScope.launch {
            try {
                val ok = realtimeManager.advancePayout(p.id, allowedFrom, "REJECTED", mapOf("Note" to note))
                if (ok) {
                    // Only the one rejection that won returns the money, so it can never be returned twice
                    repository.getUserById(p.operatorId)?.let { op ->
                        repository.updateUser(op.copy(balance = op.balance + p.amount))
                    }
                    realtimeManager.updateUserBalance(p.operatorId, p.amount)
                    addAuditLog("PAYOUT_REJECTED", "₱${p.amount} payout for ${p.operatorId} rejected by ${me.userID}: $note")
                    payoutMessage = "Request rejected. The money went back to ${p.operatorName}'s balance."
                } else {
                    payoutMessage = "That request was already handled."
                }
            } catch (e: Exception) {
                handledPayouts.remove(p.id + ":REJECTED")
                Log.e("Payout", "Reject failed", e)
                payoutMessage = "Something went wrong. Please try again."
            }
        }
    }

    /** Loader: the GCash payment was sent. The GCash reference number is kept as proof. */
    fun markPayoutPaid(p: PayoutRequest, reference: String): String? {
        val loader = currentUser
        if (currentUserRole != UserRole.LOADER || loader == null) return "Please log in again."
        val ref = reference.trim().uppercase()
        if (!Regex("^[A-Z0-9]{6,30}$").matches(ref)) {
            return "Enter the GCash reference number (letters and numbers, at least 6)."
        }
        if (p.isCash) return "Use the cash button for cash payouts."
        if (payouts.any { it.status == "PAID" && it.reference.equals(ref, ignoreCase = true) }) {
            return "This reference number was already used for another payout."
        }
        if (!handledPayouts.add(p.id + ":PAID")) return null
        viewModelScope.launch {
            try {
                val ok = realtimeManager.advancePayout(
                    p.id, setOf("APPROVED"), "PAID",
                    mapOf("PaidBy" to loader.userID, "PaidAt" to System.currentTimeMillis(), "Reference" to ref)
                )
                if (ok) {
                    val tx = Transaction(
                        userID = p.operatorId,
                        driverID = loader.userID,
                        amount = p.amount,
                        method = "PAYOUT_GCASH",
                        status = "COMPLETED"
                    )
                    val txId = repository.insertTransaction(tx)
                    realtimeManager.uploadTransaction(tx.copy(transactionID = txId))
                    addAuditLog("PAYOUT_PAID", "₱${p.amount} paid to ${p.operatorId} (GCash ${p.gcashNumber}) ref $ref by ${loader.userID}")
                    payoutMessage = "Marked as paid."
                } else {
                    payoutMessage = "That request was already handled."
                }
            } catch (e: Exception) {
                handledPayouts.remove(p.id + ":PAID")
                Log.e("Payout", "Mark paid failed", e)
                payoutMessage = "Something went wrong. Please try again."
            }
        }
        return null
    }

    /** Loader: the cash was handed to the operator at the booth. The admin now owes the loader that amount. */
    fun markCashGiven(p: PayoutRequest) {
        val loader = currentUser
        if (currentUserRole != UserRole.LOADER || loader == null || !p.isCash) return
        if (!handledPayouts.add(p.id + ":PAID")) return
        viewModelScope.launch {
            try {
                val ok = realtimeManager.advancePayout(
                    p.id, setOf("APPROVED"), "PAID",
                    mapOf("PaidBy" to loader.userID, "PaidAt" to System.currentTimeMillis())
                )
                if (ok) {
                    val tx = Transaction(
                        userID = p.operatorId,
                        driverID = loader.userID,
                        amount = p.amount,
                        method = "PAYOUT_BOOTH",
                        status = "COMPLETED"
                    )
                    val txId = repository.insertTransaction(tx)
                    realtimeManager.uploadTransaction(tx.copy(transactionID = txId))
                    addAuditLog("PAYOUT_PAID_CASH", "₱${p.amount} handed in cash to ${p.operatorId} by ${loader.userID}")
                    payoutMessage = "Marked as given. The admin owes you ${String.format(Locale.US, "₱%,.2f", p.amount)}."
                } else {
                    payoutMessage = "That request was already handled."
                }
            } catch (e: Exception) {
                handledPayouts.remove(p.id + ":PAID")
                Log.e("Payout", "Mark cash given failed", e)
                payoutMessage = "Something went wrong. Please try again."
            }
        }
    }

    /** Cash payouts the loader gave out that the admin has not paid back yet. */
    val owedToLoader: Double get() = payouts.filter { it.owedToLoader }.sumOf { it.amount }

    /** Admin: the loader was paid back for every cash payout given so far. */
    fun reimburseLoader() {
        val admin = currentUser
        if (currentUserRole != UserRole.ADMIN || admin == null) return
        val owed = payouts.filter { it.owedToLoader }
        if (owed.isEmpty() || !handledPayouts.add("REIMBURSE")) return
        viewModelScope.launch {
            try {
                var count = 0
                var total = 0.0
                for (p in owed) {
                    if (realtimeManager.reimbursePayout(p.id, admin.userID)) {
                        count++
                        total += p.amount
                    }
                }
                if (count > 0) {
                    addAuditLog("LOADER_REIMBURSED", "₱$total paid back to the loader for $count cash payout(s) by ${admin.userID}")
                    payoutMessage = "Recorded: the loader was paid back ${String.format(Locale.US, "₱%,.2f", total)}."
                } else {
                    payoutMessage = "Nothing to pay back."
                }
            } catch (e: Exception) {
                Log.e("Payout", "Reimburse failed", e)
                payoutMessage = "Something went wrong. Please try again."
            } finally {
                handledPayouts.remove("REIMBURSE")
            }
        }
    }

    /** Admin: adds up the money that came in, where it is now and what the loader should be holding. */
    fun refreshReconciliation() {
        if (currentUserRole != UserRole.ADMIN || reconciliationBusy) return
        reconciliationBusy = true
        reconciliationError = null
        viewModelScope.launch {
            try {
                val txs = realtimeManager.fetchAllTransactions()
                if (txs == null) {
                    reconciliationError = "Could not load the transactions. Check the internet connection and try again."
                    return@launch
                }
                val users = allUsers.value
                val roleOf = users.associate { it.userID to it.role }
                val cal = Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                }
                val todayStart = cal.timeInMillis
                fun total(pred: (Transaction) -> Boolean) = txs.filter(pred).sumOf { it.amount }
                val legacy = txs.filter { it.method.startsWith("CASH_OUT") || it.method.startsWith("WITHDRAW_") }
                val paid = payouts.filter { it.status == "PAID" }

                reconciliation = Reconciliation(
                    generatedAt = System.currentTimeMillis(),
                    boothCash = total { it.method == "BOOTH_TOPUP" },
                    gcashReceived = total { it.method == "ONLINE_GCASH" },
                    paidToOperators = paid.sumOf { it.amount },
                    boothCashToday = total { it.method == "BOOTH_TOPUP" && it.timestamp >= todayStart },
                    gcashToday = total { it.method == "ONLINE_GCASH" && it.timestamp >= todayStart },
                    paidToday = paid.filter { it.paidAt >= todayStart }.sumOf { it.amount },
                    cashPaidOut = paid.filter { it.isCash }.sumOf { it.amount },
                    cashReimbursed = paid.filter { it.isCash && it.reimbursedAt > 0L }.sumOf { it.amount },
                    adminTopUps = total { it.method == "TOP_UP" },
                    startingDeposits = total { it.method == "DEPOSIT" },
                    clientBalances = users.filter { it.role == "CLIENT" }.sumOf { it.balance },
                    faresCollected = total { it.method == "RFID" },
                    clientLegacyOut = legacy.filter { roleOf[it.userID] == "CLIENT" }.sumOf { it.amount },
                    operatorBalances = users.filter { it.role == "OPERATOR" }.sumOf { it.balance },
                    payoutsInProgress = payouts.filter { it.status == "PENDING" || it.status == "APPROVED" }.sumOf { it.amount },
                    operatorLegacyOut = legacy.filter { roleOf[it.userID] == "OPERATOR" }.sumOf { it.amount }
                )
            } catch (e: Exception) {
                Log.e("Reconcile", "Failed", e)
                reconciliationError = "Something went wrong while adding up the money."
            } finally {
                reconciliationBusy = false
            }
        }
    }

    // --- DISCOUNT ID CHECK: the client sends a photo of an ID, the admin approves it ---

    /** Admin: every discount request. */
    var discountRequests by mutableStateOf<List<DiscountRequest>>(emptyList())

    /** Client: their own discount request, if they sent one. */
    var myDiscount by mutableStateOf<DiscountRequest?>(null)

    var discountMessage by mutableStateOf<String?>(null)
    private var discountsDisposer: (() -> Unit)? = null
    private val handledDiscounts = mutableSetOf<String>()

    private fun watchDiscounts() {
        discountsDisposer?.invoke()
        discountsDisposer = null
        discountRequests = emptyList()
        myDiscount = null
        val me = currentUser
        discountsDisposer = when {
            currentUserRole == UserRole.ADMIN -> realtimeManager.listenToDiscountRequests { discountRequests = it }
            currentUserRole == UserRole.CLIENT && me != null ->
                realtimeManager.listenToDiscountRequest(me.userID) { myDiscount = it }
            else -> null
        }
    }

    private fun stopWatchingDiscounts() {
        discountsDisposer?.invoke()
        discountsDisposer = null
        discountRequests = emptyList()
        myDiscount = null
        discountMessage = null
        handledDiscounts.clear()
    }

    /** Client: the request was rejected, so send a new photo of the ID. Returns an error message, or null when sent. */
    fun resubmitDiscountId(idPhoto: String): String? {
        val me = currentUser
        val current = myDiscount
        if (me == null || currentUserRole != UserRole.CLIENT) return "Please log in again."
        if (current == null || current.status != "REJECTED") return "There is nothing to send again."
        realtimeManager.submitDiscountRequest(
            DiscountRequest(userId = me.userID, userName = me.name, requestedType = current.requestedType),
            idPhoto
        )
        return null
    }

    /** Admin: opens one ID photo. Null if it is not available (yet). */
    suspend fun loadDiscountId(userId: String): android.graphics.Bitmap? {
        val text = realtimeManager.fetchDiscountId(userId) ?: return null
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { IdPhoto.decode(text) }
    }

    /** Admin: the ID checks out, so the account gets the discounted fare from now on. */
    fun approveDiscount(req: DiscountRequest) {
        val admin = currentUser
        if (currentUserRole != UserRole.ADMIN || admin == null) return
        val key = req.userId + ":" + req.submittedAt + ":A"
        if (!handledDiscounts.add(key)) return
        viewModelScope.launch {
            try {
                val ok = realtimeManager.decideDiscount(
                    req.userId, "APPROVED",
                    mapOf("ReviewedBy" to admin.userID, "ReviewedAt" to System.currentTimeMillis(), "Note" to "")
                )
                if (ok) {
                    repository.getUserById(req.userId)?.let { repository.updateUser(it.copy(passengerType = req.requestedType)) }
                    realtimeManager.updateUserPassengerType(req.userId, req.requestedType)
                    realtimeManager.deleteDiscountId(req.userId)
                    addAuditLog("DISCOUNT_APPROVED", "${passengerTypeLabel(req.requestedType)} discount approved for ${req.userId} by ${admin.userID}")
                    discountMessage = "Approved. ${req.userName} now pays the ${passengerTypeLabel(req.requestedType)} fare."
                } else {
                    discountMessage = "That request was already handled."
                }
            } catch (e: Exception) {
                handledDiscounts.remove(key)
                Log.e("Discount", "Approve failed", e)
                discountMessage = "Something went wrong. Please try again."
            }
        }
    }

    /** Admin: the ID does not check out. The account stays on the regular fare and the client may send a new photo. */
    fun rejectDiscount(req: DiscountRequest, reason: String) {
        val admin = currentUser
        if (currentUserRole != UserRole.ADMIN || admin == null) return
        val key = req.userId + ":" + req.submittedAt + ":R"
        if (!handledDiscounts.add(key)) return
        val note = reason.trim().take(120).ifBlank { "The ID could not be verified." }
        viewModelScope.launch {
            try {
                val ok = realtimeManager.decideDiscount(
                    req.userId, "REJECTED",
                    mapOf("ReviewedBy" to admin.userID, "ReviewedAt" to System.currentTimeMillis(), "Note" to note)
                )
                if (ok) {
                    realtimeManager.deleteDiscountId(req.userId)
                    addAuditLog("DISCOUNT_REJECTED", "${passengerTypeLabel(req.requestedType)} discount rejected for ${req.userId} by ${admin.userID}: $note")
                    discountMessage = "Rejected. ${req.userName} can send a new photo."
                } else {
                    discountMessage = "That request was already handled."
                }
            } catch (e: Exception) {
                handledDiscounts.remove(key)
                Log.e("Discount", "Reject failed", e)
                discountMessage = "Something went wrong. Please try again."
            }
        }
    }

    // --- SUPPORT CHAT (client <-> admin) ---

    private var threadsDisposer: (() -> Unit)? = null
    private var messagesDisposer: (() -> Unit)? = null
    private var lastSupportSendAt = 0L

    /** Unread replies for the signed-in client or operator, across messages and card requests. */
    val myUnreadMessages: Int get() = supportThreads.sumOf { it.clientUnread }

    /** Starts listening for conversations (admin: all of them, client: their own messages and card requests). */
    fun watchSupportThreads() {
        threadsDisposer?.invoke()
        val me = currentUser
        threadsDisposer = when {
            currentUserRole == UserRole.ADMIN ->
                realtimeManager.listenToSupportThreads { supportThreads = it }
            currentUserRole == UserRole.CLIENT && me != null -> {
                var messages: SupportThread? = null
                var cards: SupportThread? = null
                val stopMessages = realtimeManager.listenToSupportThread(me.userID) { thread ->
                    messages = thread
                    supportThreads = listOfNotNull(messages, cards)
                }
                val stopCards = realtimeManager.listenToSupportThread(cardThreadId(me.userID)) { thread ->
                    cards = thread
                    supportThreads = listOfNotNull(messages, cards)
                }
                ({ stopMessages(); stopCards() })
            }
            currentUserRole == UserRole.OPERATOR && me != null ->
                realtimeManager.listenToSupportThread(me.userID) { thread -> supportThreads = listOfNotNull(thread) }
            else -> null
        }
    }

    fun stopWatchingSupportThreads() {
        threadsDisposer?.invoke()
        threadsDisposer = null
        supportThreads = emptyList()
    }

    fun openSupportChat(clientId: String) {
        messagesDisposer?.invoke()
        openChatClientId = clientId
        supportMessages = emptyList()
        messagesDisposer = realtimeManager.listenToSupportMessages(clientId) { supportMessages = it }
        markSupportRead(clientId)
    }

    fun closeSupportChat() {
        messagesDisposer?.invoke()
        messagesDisposer = null
        openChatClientId = null
        supportMessages = emptyList()
    }

    /** Clears the unread counter for whoever is looking at the chat. */
    fun markSupportRead(clientId: String) {
        val thread = supportThreads.find { it.clientId == clientId } ?: return
        val role = if (currentUserRole == UserRole.ADMIN) "ADMIN" else "CLIENT"
        val unread = if (role == "ADMIN") thread.adminUnread else thread.clientUnread
        if (unread > 0) realtimeManager.markSupportRead(clientId, role)
    }

    fun sendSupportMessage(text: String) {
        val threadId = openChatClientId ?: return
        val clean = text.filter { it == '\n' || !it.isISOControl() }.trim().take(500)
        if (clean.isEmpty()) return

        val now = System.currentTimeMillis()
        if (now - lastSupportSendAt < 400) return // stops accidental double sends
        lastSupportSendAt = now

        val me = currentUser
        when {
            currentUserRole == UserRole.ADMIN -> {
                val thread = supportThreads.find { it.clientId == threadId }
                realtimeManager.sendSupportMessage(
                    threadId = threadId,
                    kind = thread?.kind ?: SupportKind.CLIENT,
                    displayName = thread?.clientName ?: "",
                    refUserId = thread?.refUserId ?: "",
                    refEmail = thread?.refEmail ?: "",
                    senderRole = "ADMIN",
                    senderName = "Admin",
                    text = clean
                )
            }
            (currentUserRole == UserRole.CLIENT || currentUserRole == UserRole.OPERATOR) && me != null -> {
                realtimeManager.sendSupportMessage(
                    threadId = threadId,
                    kind = when {
                        currentUserRole == UserRole.OPERATOR -> SupportKind.OPERATOR
                        threadId.startsWith("CARD-") -> SupportKind.CARD
                        else -> SupportKind.CLIENT
                    },
                    displayName = me.name,
                    refUserId = me.userID,
                    refEmail = me.contactInfo,
                    senderRole = currentUserRole.name,
                    senderName = me.name,
                    text = clean
                )
            }
            threadId.startsWith("FP-") -> {
                // Someone who is not logged in, following up on their password request
                realtimeManager.sendSupportMessage(
                    threadId = threadId,
                    kind = SupportKind.FORGOT_PASSWORD,
                    displayName = forgotDisplayName,
                    refUserId = forgotUid,
                    refEmail = forgotEmail,
                    senderRole = "GUEST",
                    senderName = forgotDisplayName.ifBlank { "Guest" },
                    text = clean
                )
            }
        }
    }

    // --- CLIENT CARD CONCERNS (disable / enable a card, ask for a new one) ---

    /**
     * The client turns their own card off (lost) or back on (found).
     * Turning it back on needs the account password. Returns an error message, or null on success.
     */
    fun setMyCardEnabled(enable: Boolean, password: String = ""): String? {
        val user = currentUser
        val card = currentCard
        if (user == null || currentUserRole != UserRole.CLIENT) return "Please log in again."
        if (card == null) return "No card is linked to your account yet."
        if (card.status != "ACTIVE" && card.status != "DISABLED") {
            return "This card was blocked by the admin. Please send a concern in your Inbox."
        }
        if (enable && !SecurityUtils.verifyPassword(password, user.password)) return "Incorrect password."
        val newStatus = if (enable) "ACTIVE" else "DISABLED"
        if (card.status == newStatus) return null

        val updated = card.copy(status = newStatus)
        currentCard = updated
        viewModelScope.launch {
            repository.insertCard(updated)
            realtimeManager.uploadRfidCard(updated)
        }
        addAuditLog(
            if (enable) "CARD_ENABLED" else "CARD_DISABLED",
            "${user.userID} ${if (enable) "enabled" else "disabled"} card ${card.cardID}"
        )
        return null
    }

    /**
     * The client asks the admin for a new card. It arrives in the admin's Card requests tab (and the
     * client's Inbox, under Card requests) as its own conversation. A lost card is switched off straight away.
     * reason is LOST, DAMAGED, NO_CARD or OTHER. Returns an error message, or null on success.
     */
    fun requestNewCard(reason: String, note: String): String? {
        val user = currentUser
        if (user == null || currentUserRole != UserRole.CLIENT) return "Please log in again."
        val now = System.currentTimeMillis()
        val last = sessionStore?.lastCardRequest(user.userID) ?: 0L
        if (now - last < 24L * 60 * 60 * 1000) {
            return "You already sent a card request today. The admin will reply in your Inbox."
        }
        val label = when (reason) {
            "LOST" -> "Lost card"
            "DAMAGED" -> "Damaged card"
            "NO_CARD" -> "I don't have a card yet"
            else -> "Other"
        }
        val cleanNote = note.filter { it == '\n' || !it.isISOControl() }.trim().take(250)
        val text = ("CARD REQUEST - $label" + if (cleanNote.isNotEmpty()) ": $cleanNote" else "").take(500)

        realtimeManager.sendSupportMessage(
            threadId = cardThreadId(user.userID),
            kind = SupportKind.CARD,
            displayName = user.name,
            refUserId = user.userID,
            refEmail = user.contactInfo,
            senderRole = "CLIENT",
            senderName = user.name,
            text = text
        )
        sessionStore?.saveCardRequest(user.userID, now)
        if (reason == "LOST" && currentCard?.status == "ACTIVE") setMyCardEnabled(false)
        addAuditLog("CARD_REQUEST", "${user.userID} requested a new card ($label)")
        return null
    }

    // --- FORGOT PASSWORD (goes to the admin's Support tab) ---

    fun openForgotPassword() {
        forgotThreadId = null
        forgotError = null
        showForgotPasswordDialog = true
    }

    fun closeForgotPassword() {
        showForgotPasswordDialog = false
        if (forgotThreadId != null) closeSupportChat()
        forgotThreadId = null
        forgotError = null
    }

    /** Sends "I forgot my password" to the admin with the UID and email the person typed. */
    fun submitForgotPasswordRequest(uid: String, email: String) {
        val cleanUid = uid.trim()
        val cleanEmail = InputValidation.normalizeEmail(email)
        val threadId = "FP-" + cleanUid.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
        val problem = (if (threadId.length <= 3) "Please enter your UID." else null)
            ?: InputValidation.emailError(cleanEmail)
        if (problem != null) {
            forgotError = problem
            return
        }
        forgotError = null

        viewModelScope.launch {
            val user = repository.getUserById(cleanUid)
            forgotUid = cleanUid
            forgotEmail = cleanEmail
            forgotDisplayName = user?.name ?: "Unknown account"
            realtimeManager.sendSupportMessage(
                threadId = threadId,
                kind = SupportKind.FORGOT_PASSWORD,
                displayName = forgotDisplayName,
                refUserId = cleanUid,
                refEmail = cleanEmail,
                senderRole = "GUEST",
                senderName = forgotDisplayName.ifBlank { "Guest" },
                text = "I forgot my password.\nUID: $cleanUid\nEmail: $cleanEmail"
            )
            // Show the admin's replies right here
            messagesDisposer?.invoke()
            openChatClientId = threadId
            supportMessages = emptyList()
            messagesDisposer = realtimeManager.listenToSupportMessages(threadId) { supportMessages = it }
            forgotThreadId = threadId
        }
    }

    /** Admin: does the UID and email in this request belong to a real account? */
    suspend fun recoveryAccountMatches(thread: SupportThread): Boolean {
        val user = repository.getUserById(thread.refUserId) ?: return false
        return user.contactInfo.trim().equals(thread.refEmail.trim(), ignoreCase = true)
    }

    private fun generateTempPassword(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghjkmnpqrstuvwxyz23456789"
        val random = java.security.SecureRandom()
        return (1..8).map { chars[random.nextInt(chars.length)] }.joinToString("")
    }

    /** Admin: gives the account a temporary password and sends it in the chat. Returns an error message, or null. */
    suspend fun resetPasswordFromRequest(thread: SupportThread): String? {
        val user = repository.getUserById(thread.refUserId) ?: return "No account was found with that UID."
        if (!user.contactInfo.trim().equals(thread.refEmail.trim(), ignoreCase = true)) {
            return "The email does not match this account."
        }
        if (user.role == "ADMIN") return "Admin passwords can't be reset from a request."

        val temporary = generateTempPassword()
        val updated = user.copy(password = SecurityUtils.hashPassword(temporary))
        repository.updateUser(updated)
        realtimeManager.uploadUserAccount(updated)
        addAuditLog("PASSWORD_RESET", "Temporary password issued for ${user.userID}")
        realtimeManager.sendSupportMessage(
            threadId = thread.clientId,
            kind = thread.kind,
            displayName = thread.clientName,
            refUserId = thread.refUserId,
            refEmail = thread.refEmail,
            senderRole = "ADMIN",
            senderName = "Admin",
            text = "Your password was reset.\nTemporary password: $temporary\nPlease log in and change it right away."
        )
        return null
    }

    // --- AUTH LOGIC ---

    // --- LOGIN LIMIT: 5 wrong tries, then a 60 second wait ---

    private val maxLoginAttempts = 5
    private val lockoutMillis = 60_000L
    private var lockJob: kotlinx.coroutines.Job? = null

    /** True when this kind of login may be tried now. While locked it starts the countdown message. */
    private fun loginAllowed(role: String): Boolean {
        val until = sessionStore?.lockedUntil(role) ?: 0L
        if (until - System.currentTimeMillis() > 0) {
            startLockCountdown(until)
            return false
        }
        return true
    }

    private fun startLockCountdown(until: Long) {
        lockJob?.cancel()
        lockJob = viewModelScope.launch {
            var first = true
            while (true) {
                val left = (until - System.currentTimeMillis() + 999) / 1000
                if (left <= 0) break
                // Stop updating if the person moved on and the message was cleared
                if (!first && loginError?.startsWith("Too many failed attempts") != true) return@launch
                loginError = "Too many failed attempts. Try again in ${left}s."
                first = false
                delay(1000)
            }
            if (loginError?.startsWith("Too many failed attempts") == true) loginError = null
        }
    }

    private fun loginFailed(role: String, message: String) {
        val store = sessionStore
        if (store == null) {
            loginError = message
            return
        }
        val count = store.failedLogins(role) + 1
        if (count >= maxLoginAttempts) {
            store.saveFailedLogins(role, 0)
            val until = System.currentTimeMillis() + lockoutMillis
            store.saveLockedUntil(role, until)
            startLockCountdown(until)
        } else {
            store.saveFailedLogins(role, count)
            val left = maxLoginAttempts - count
            loginError = "$message ($left attempt${if (left == 1) "" else "s"} left)"
        }
    }

    private fun loginSucceeded(role: String) {
        lockJob?.cancel()
        sessionStore?.saveFailedLogins(role, 0)
        sessionStore?.saveLockedUntil(role, 0L)
    }

    // --- LOW BALANCE REMINDER hooks (set by MainActivity) ---

    var onClientBalance: ((userId: String, balance: Double) -> Unit)? = null
    var onClientSession: ((userId: String?) -> Unit)? = null
    private var balanceWatchJob: kotlinx.coroutines.Job? = null

    private fun watchClientBalance(user: UserAccount) {
        balanceWatchJob?.cancel()
        onClientSession?.invoke(user.userID)
        balanceWatchJob = viewModelScope.launch {
            repository.allUsers
                .map { list -> list.firstOrNull { it.userID == user.userID }?.balance }
                .filterNotNull()
                .distinctUntilChanged()
                .collect { onClientBalance?.invoke(user.userID, it) }
        }
    }

    private fun stopWatchingClientBalance() {
        balanceWatchJob?.cancel()
        balanceWatchJob = null
        onClientSession?.invoke(null)
    }

    private fun greet(user: UserAccount) {
        welcomeMessage = "Welcome back, ${user.name}!"
    }

    fun clearWelcome() {
        welcomeMessage = null
    }

    /** Signs a client or operator in: opens their screen, starts chat updates and shows the welcome banner. */
    private suspend fun startSession(user: UserAccount, role: UserRole, remember: Boolean, loginName: String) {
        currentUserRole = role
        currentUser = user
        adminStatus = null
        scannerStatus = null
        cardLookup = null
        when (role) {
            UserRole.OPERATOR -> currentScreen = Screen.OperatorTerminal.route
            UserRole.LOADER -> currentScreen = Screen.LoaderPanel.route
            UserRole.CLIENT -> {
                currentCard = repository.getCardByUserId(user.userID)
                seenFareNoticeAt = sessionStore?.seenFareNotice(user.userID) ?: 0L
                currentScreen = Screen.ClientDashboard.route
            }
            else -> {}
        }
        isSessionRemembered = remember
        if (remember) {
            sessionStore?.save(user.userID, user.role)
            sessionStore?.saveLastLogin(role.name, loginName)
        } else {
            sessionStore?.clear()
            sessionStore?.clearLastLogin(role.name)
        }
        watchSupportThreads()
        watchClientTransactions()
        watchTopUps()
        watchPayouts()
        watchDiscounts()
        if (role == UserRole.CLIENT) watchClientBalance(user)
        greet(user)
    }

    fun adminLogin(password: String) {
        if (!loginAllowed("ADMIN")) return
        viewModelScope.launch {
            val admin = repository.getUserById("ADMIN001")
            if (admin != null && SecurityUtils.verifyPassword(password, admin.password)) {
                loginSucceeded("ADMIN")
                adminUsingDefaultPassword = password == "admin123"
                currentUserRole = UserRole.ADMIN
                currentUser = admin
                currentScreen = Screen.AdminPanel.route
                adminStatus = null
                watchSupportThreads()
                watchPayouts()
                watchDiscounts()
                greet(admin)
                return@launch
            }
            loginFailed("ADMIN", "Invalid Admin Credentials")
        }
    }

    /** Operators log in with the username and password they chose when they registered. */
    fun operatorLogin(username: String, password: String, remember: Boolean = false) {
        if (!loginAllowed("OPERATOR")) return
        val typed = username.trim()
        viewModelScope.launch {
            val user = repository.getUserByUsername(InputValidation.normalizeUsername(typed))
                ?: repository.getUserById(typed) // older accounts that have no username yet
            if (user == null || user.role != "OPERATOR" || !SecurityUtils.verifyPassword(password, user.password)) {
                loginFailed("OPERATOR", "Invalid username or password")
                return@launch
            }
            loginSucceeded("OPERATOR")
            when (user.accountStatus) {
                "PENDING" -> {
                    loginError = "Your application as Operator is still being reviewed."
                    return@launch
                }
                "REJECTED" -> {
                    loginError = "Your operator application was not approved."
                    return@launch
                }
            }
            startSession(user, UserRole.OPERATOR, remember, typed)
        }
    }

    /** Loaders are created by the admin and log in with the username and password the admin set. */
    fun loaderLogin(username: String, password: String, remember: Boolean = false) {
        if (!loginAllowed("LOADER")) return
        val typed = username.trim()
        viewModelScope.launch {
            val user = repository.getUserByUsername(InputValidation.normalizeUsername(typed))
                ?: repository.getUserById(typed)
            if (user == null || user.role != "LOADER" || !SecurityUtils.verifyPassword(password, user.password)) {
                loginFailed("LOADER", "Invalid username or password")
                return@launch
            }
            loginSucceeded("LOADER")
            if (user.accountStatus != "ACTIVE") {
                loginError = "This loader account is not active."
                return@launch
            }
            startSession(user, UserRole.LOADER, remember, typed)
        }
    }

    private suspend fun generateLoaderId(): String {
        repeat(20) {
            val candidate = "LD" + (100000..999999).random()
            if (repository.getUserById(candidate) == null) return candidate
        }
        return "LD" + System.currentTimeMillis()
    }

    private suspend fun generateOperatorId(): String {
        repeat(20) {
            val candidate = "OP" + (100000..999999).random()
            if (repository.getUserById(candidate) == null) return candidate
        }
        return "OP" + System.currentTimeMillis()
    }

    /** An operator applies for an account. The admin must approve it before they can log in. */
    fun operatorRegister(name: String, username: String, contact: String, password: String, confirmPassword: String) {
        val cleanName = InputValidation.normalizeName(name)
        val cleanUsername = InputValidation.normalizeUsername(username)
        val problem = InputValidation.nameError(cleanName)
            ?: InputValidation.usernameError(cleanUsername)
            ?: InputValidation.contactError(contact, required = true)
            ?: InputValidation.passwordError(password)
            ?: if (password != confirmPassword) "Passwords do not match." else null
        if (problem != null) {
            loginError = problem
            return
        }

        viewModelScope.launch {
            if (repository.getUserByUsername(cleanUsername) != null) {
                loginError = "That username is already taken."
                return@launch
            }
            val cleanContact = contact.trim().let {
                if (InputValidation.isValidEmail(it)) InputValidation.normalizeEmail(it) else it
            }
            val applicant = UserAccount(
                userID = generateOperatorId(),
                name = cleanName,
                username = cleanUsername,
                password = SecurityUtils.hashPassword(password),
                role = "OPERATOR",
                contactInfo = cleanContact,
                accountStatus = "PENDING"
            )
            repository.insertUser(applicant)
            realtimeManager.uploadUserAccount(applicant)
            loginError = null
            operatorApplicationNotice = "Your application as Operator is being reviewed."
        }
    }

    fun dismissOperatorNotice() {
        operatorApplicationNotice = null
    }

    fun approveOperator(user: UserAccount) = setOperatorStatus(user, "ACTIVE", "OPERATOR_APPROVED")

    fun rejectOperator(user: UserAccount) = setOperatorStatus(user, "REJECTED", "OPERATOR_REJECTED")

    private fun setOperatorStatus(user: UserAccount, status: String, action: String) {
        viewModelScope.launch {
            val updated = user.copy(accountStatus = status)
            repository.updateUser(updated)
            realtimeManager.uploadUserAccount(updated)
            addAuditLog(action, "Operator ${user.userID} (${user.name})")
            adminStatus = if (status == "ACTIVE") "Operator approved" else "Operator application rejected"
        }
    }

    /** Clients log in with their username and password. */
    fun clientLogin(identifier: String, password: String, remember: Boolean = false) {
        if (!loginAllowed("CLIENT")) return
        val typed = identifier.trim()
        viewModelScope.launch {
            val user = repository.getUserByUsername(InputValidation.normalizeUsername(typed))
                ?: (if (typed.contains("@")) repository.getUserByContact(InputValidation.normalizeEmail(typed)) else null)
                ?: repository.getUserByName(typed) // older accounts that have no username yet
            if (user != null && user.role == "CLIENT" && SecurityUtils.verifyPassword(password, user.password)) {
                loginSucceeded("CLIENT")
                startSession(user, UserRole.CLIENT, remember, typed)
            } else {
                loginFailed("CLIENT", "Invalid username or password")
            }
        }
    }

    fun clientRegister(
        uid: String,
        name: String,
        username: String,
        email: String,
        password: String,
        confirmPassword: String,
        passengerType: String = PassengerType.REGULAR,
        idPhoto: String? = null
    ) {
        val cleanName = InputValidation.normalizeName(name)
        val cleanUsername = InputValidation.normalizeUsername(username)
        val cleanEmail = InputValidation.normalizeEmail(email)
        val wantsDiscount = isDiscountedPassenger(passengerType)
        val problem = (if (uid.isBlank()) "Please scan your card first." else null)
            ?: InputValidation.nameError(cleanName)
            ?: InputValidation.usernameError(cleanUsername)
            ?: InputValidation.emailError(cleanEmail)
            ?: InputValidation.passwordError(password)
            ?: if (password != confirmPassword) "Passwords do not match." else null
            ?: if (wantsDiscount && idPhoto.isNullOrBlank()) "Please add a photo of your ID for the discounted fare." else null
        if (problem != null) {
            loginError = problem
            return
        }

        viewModelScope.launch {
            val cleanUid = normalizeUid(uid)
            if (cleanUid.isBlank()) {
                loginError = "Please scan your card again."
                return@launch
            }

            // Make sure we know about cards registered on other devices
            try {
                repository.syncCards(realtimeManager.fetchAllCards())
            } catch (_: Exception) {
            }

            val existingCard = repository.getCardById(cleanUid)
            if (existingCard != null) {
                val owner = repository.getUserById(existingCard.userID)
                if (owner != null) {
                    loginError = "This Card is Registered to ${owner.name}"
                    return@launch
                }
                // Left over from a deleted account: free it so the card can be used again
                repository.deleteCard(existingCard.cardID)
                realtimeManager.deleteCard(existingCard.cardID)
            }
            if (repository.getUserById(cleanUid) != null) {
                loginError = "This card is already registered."
                return@launch
            }
            if (repository.getUserByUsername(cleanUsername) != null) {
                loginError = "That username is already taken."
                return@launch
            }
            if (repository.getUserByContact(cleanEmail) != null) {
                loginError = "This email is already registered."
                return@launch
            }

            val newUser = UserAccount(
                userID = cleanUid,
                name = cleanName,
                username = cleanUsername,
                password = SecurityUtils.hashPassword(password),
                role = "CLIENT",
                balance = AppConfig.NEW_ACCOUNT_BALANCE,
                contactInfo = cleanEmail,
                // A discount only starts once the admin has checked the ID, so until then the regular fare applies
                passengerType = PassengerType.REGULAR
            )
            val newCard = RfidCard(cardID = cleanUid, userID = cleanUid)

            repository.insertUser(newUser)
            repository.insertCard(newCard)
            realtimeManager.uploadUserAccount(newUser)
            realtimeManager.uploadRfidCard(newCard)
            if (AppConfig.NEW_ACCOUNT_BALANCE > 0) {
                val depositTx = Transaction(userID = cleanUid, amount = AppConfig.NEW_ACCOUNT_BALANCE, method = "DEPOSIT", status = "COMPLETED")
                val depositId = repository.insertTransaction(depositTx)
                realtimeManager.uploadTransaction(depositTx.copy(transactionID = depositId))
            }
            if (wantsDiscount && idPhoto != null) {
                realtimeManager.submitDiscountRequest(
                    DiscountRequest(userId = cleanUid, userName = cleanName, requestedType = passengerType),
                    idPhoto
                )
            }
            cardLookup = null
            loginError = if (wantsDiscount) DISCOUNT_PENDING_NOTICE else "Registered! You can now login with your username."
        }
    }

    /** The username this device used last time, so the login box can be pre-filled. */
    fun lastLoginName(role: String): String = sessionStore?.lastLogin(role) ?: ""

    /** Called when the splash screen ends: signs the user back in if this device remembers them. */
    fun finishSplash() {
        val savedId = sessionStore?.savedUserId()
        val savedRole = sessionStore?.savedRole()
        val role = when (savedRole) {
            "OPERATOR" -> UserRole.OPERATOR
            "CLIENT" -> UserRole.CLIENT
            "LOADER" -> UserRole.LOADER
            else -> null
        }
        if (savedId == null || role == null) {
            navigateTo(Screen.Welcome.route)
            return
        }
        viewModelScope.launch {
            // Give the local database a moment to fill in if the app has only just started
            var user = repository.getUserById(savedId)
            var attempts = 0
            while (user == null && attempts < 8) {
                delay(500.milliseconds)
                user = repository.getUserById(savedId)
                attempts++
            }
            if (user != null && user.role == savedRole && user.accountStatus == "ACTIVE") {
                startSession(user, role, remember = true, loginName = user.username.ifBlank { user.userID })
            } else {
                sessionStore?.clear()
                navigateTo(Screen.Welcome.route)
            }
        }
    }

    fun changePassword(oldPass: String, newPass: String) {
        val user = currentUser ?: return
        InputValidation.passwordError(newPass)?.let {
            loginError = it
            return
        }
        if (user.role != "ADMIN" && !SecurityUtils.verifyPassword(oldPass, user.password)) {
            loginError = "Incorrect current password"
            return
        }
        viewModelScope.launch {
            val updatedUser = user.copy(password = SecurityUtils.hashPassword(newPass))
            repository.updateUser(updatedUser)
            realtimeManager.uploadUserAccount(updatedUser)
            currentUser = updatedUser
            if (user.role == "ADMIN") adminUsingDefaultPassword = false
            loginError = "Password updated successfully"
            showChangePasswordDialog = false
        }
    }

    fun logout() {
        stopWatchingSupportThreads()
        stopWatchingClientTransactions()
        stopWatchingTopUps()
        stopWatchingPayouts()
        stopWatchingDiscounts()
        stopWatchingClientBalance()
        clearLoaderSession()
        adminUsingDefaultPassword = false
        closeSupportChat()
        currentUserRole = UserRole.NONE
        currentScreen = Screen.Welcome.route
        currentUser = null
        currentCard = null
        scannedUid = null
        scannedUser = null
        paymentStatus = null
        loginError = null
        adminStatus = null
        scannerStatus = null
        welcomeMessage = null
        cardLookup = null
        isSessionRemembered = false
        sessionStore?.clear()
    }

    // --- RFID LOGIC ---

    /** A card was tapped outside the operator terminal: remember its ID and who owns it (if anyone). */
    private fun lookUpCard(data: String) {
        val uid = normalizeUid(data)
        if (uid.isBlank()) return
        viewModelScope.launch {
            try {
                var card = repository.getCardById(uid)
                if (card == null) {
                    repository.syncCards(realtimeManager.fetchAllCards())
                    card = repository.getCardById(uid)
                }
                val owner = card?.let { repository.getUserById(it.userID) }
                if (card != null && owner == null) {
                    // Left over from a deleted account: free it so it can be registered again
                    repository.deleteCard(card.cardID)
                    realtimeManager.deleteCard(card.cardID)
                }
                cardLookup = CardLookup(uid = uid, ownerName = owner?.name)
                onPlaySound?.invoke(SoundType.SCAN)
            } catch (e: Exception) {
                Log.e("Scanner", "Card lookup failed", e)
            }
        }
    }

    fun clearCardLookup() {
        cardLookup = null
    }

    fun onUidScanned(data: String) {
        if (currentUserRole == UserRole.LOADER) {
            loaderScan(data)
            return
        }
        if (currentUserRole != UserRole.OPERATOR) {
            lookUpCard(data)
            return
        }
        if (isProcessing) return

        val uid = normalizeUid(data)
        if (uid.isBlank()) {
            if (data.isNotBlank()) {
                paymentStatus = "Invalid Scan"
                onPlaySound?.invoke(SoundType.ERROR)
            }
            return
        }

        isProcessing = true
        scannedUid = uid
        onPlaySound?.invoke(SoundType.SCAN)
        
        viewModelScope.launch {
            try {
                var card = repository.getCardById(uid)
                if (card == null) {
                    val cloudCards = realtimeManager.fetchAllCards()
                    repository.syncCards(cloudCards)
                    card = repository.getCardById(uid)
                }

                if (card != null && repository.getUserById(card.userID) == null) {
                    // The passenger's account was deleted but the card record was left behind
                    repository.deleteCard(card.cardID)
                    realtimeManager.deleteCard(card.cardID)
                    card = null
                }

                if (card != null) {
                    scannedUser = repository.getUserById(card.userID)
                    paymentStatus = "Processing..."
                    delay(1000.milliseconds)
                    
                    if (card.status == "ACTIVE") {
                        processDeduction(card)
                    } else { 
                        paymentStatus = "Card Blocked"
                        logValidation(null, "DECLINED_BLOCKED")
                        onPlaySound?.invoke(SoundType.ERROR)
                        isProcessing = false 
                    }
                } else { 
                    paymentStatus = "Card is not registered"
                    scannedUser = null
                    onPlaySound?.invoke(SoundType.ERROR)
                    logValidation(null, "DECLINED_UNREGISTERED")
                    isProcessing = false
                }
            } catch (e: Exception) { 
                paymentStatus = "System Error"
                Log.e("Scanner", "Processing failure", e)
                isProcessing = false 
            }
        }
    }

    private suspend fun processDeduction(card: RfidCard) {
        val user = repository.getUserById(card.userID)
        val amount = fareFor(user?.passengerType ?: PassengerType.REGULAR)
        
        if (user == null || user.balance < amount) {
            paymentStatus = "Insufficient Funds"
            onResponseToArduino?.invoke("DECLINED\n")
            logValidation(null, "DECLINED_FUNDS")
            onPlaySound?.invoke(SoundType.ERROR)
            isProcessing = false
            return
        }
        
        val userName = user.name
        val newBalance = user.balance - amount
        val newUser = user.copy(balance = newBalance)
        
        val opId = currentUser?.userID ?: ""
        val transaction = Transaction(userID = user.userID, driverID = opId, amount = amount)
        val txId = repository.insertTransaction(transaction)
        val transactionWithId = transaction.copy(transactionID = txId)
        
        repository.updateUser(newUser)
        realtimeManager.updateUserBalance(user.userID, -amount)
        
        if (opId.isNotBlank() && currentUserRole == UserRole.OPERATOR) {
            val operator = currentUser
            if (operator != null) {
                val updatedOperator = operator.copy(balance = operator.balance + amount)
                repository.updateUser(updatedOperator)
                realtimeManager.updateUserBalance(opId, amount)
                currentUser = updatedOperator
            }
        }
        
        realtimeManager.uploadTransaction(transactionWithId)
        logValidation(txId, "APPROVED")
        
        val lowBalanceMsg = if (newBalance < regularFare) "\nCRITICAL: Reload now!"
                           else if (newBalance < regularFare * 3) "\nWarning: Low Balance"
                           else ""

        paymentStatus = "Paid: ₱${String.format(Locale.US, "%.2f", amount)} ($userName - ${passengerTypeLabel(user.passengerType)})$lowBalanceMsg"
        onResponseToArduino?.invoke("APPROVED\n")
        onPlaySound?.invoke(SoundType.SUCCESS)
        
        delay(2000.milliseconds)
        isProcessing = false
    }

    private fun logValidation(txId: Long?, result: String) {
        viewModelScope.launch {
            val log = ValidationLog(transactionID = txId, validatorID = currentUser?.userID ?: "SYS", result = result)
            repository.insertValidationLog(log)
            realtimeManager.uploadValidationLog(log)
        }
    }

    fun topUpBalance(userId: String, amount: Double) {
        viewModelScope.launch {
            val user = repository.getUserById(userId) ?: return@launch
            val updatedUser = user.copy(balance = user.balance + amount)
            repository.updateUser(updatedUser)
            realtimeManager.updateUserBalance(user.userID, amount)
            
            val topUpTx = Transaction(userID = userId, amount = amount, method = "TOP_UP", status = "COMPLETED")
            val topUpId = repository.insertTransaction(topUpTx)
            realtimeManager.uploadTransaction(topUpTx.copy(transactionID = topUpId))
            adminStatus = "Topped up ₱$amount for $userId"
            addAuditLog("BALANCE_EDIT", "Added ₱$amount to $userId")
        }
    }

    fun resetTransactionsKeepProfit() {
        viewModelScope.launch {
            repository.deleteNonProfitTransactions()
            adminStatus = "Logs reset"
            addAuditLog("LOG_RESET", "Deleted non-profit transaction logs")
        }
    }

    fun clearAllTransactions() {
        viewModelScope.launch {
            repository.deleteAllTransactions()
            adminStatus = "All logs cleared"
            addAuditLog("LOG_CLEAR", "Permanently deleted ALL transaction logs")
        }
    }

    fun updateUserFully(updatedUser: UserAccount) {
        viewModelScope.launch {
            if (updatedUser.username.isNotBlank()) {
                val other = repository.getUserByUsername(updatedUser.username)
                if (other != null && other.userID != updatedUser.userID) {
                    adminStatus = "That username is already taken."
                    return@launch
                }
            }
            // Hash the password if it's updated (assuming updatedUser.password is already hashed or new plain text)
            // Actually, in the UI, if password changes, it's plain text.
            // Let's assume we hash it if it doesn't look like a hash.
            val finalUser = if (updatedUser.password.startsWith("$2a$")) {
                updatedUser
            } else {
                updatedUser.copy(password = SecurityUtils.hashPassword(updatedUser.password))
            }
            
            repository.updateUser(finalUser)
            realtimeManager.uploadUserAccount(finalUser)
            adminStatus = "Updated user ${finalUser.userID}"
            addAuditLog("USER_EDIT", "Modified user ${finalUser.userID}")
        }
    }

    /**
     * Deletes the account and its card here and in Firebase.
     * The money records are kept (for the operators' income), but detached from the old UID,
     * so the same card can be registered again later without inheriting the old history.
     */
    fun deleteUser(user: UserAccount) {
        if (user.userID == currentUser?.userID) {
            adminStatus = "You can't delete the account you are logged in with."
            return
        }
        viewModelScope.launch {
            val card = repository.getCardByUserId(user.userID)
            val archivedId = "${user.userID}~deleted${System.currentTimeMillis()}"

            repository.reassignTransactions(user.userID, archivedId)

            // Firebase first, so a sync in between cannot bring the account back
            realtimeManager.deleteUser(user.userID)
            realtimeManager.deleteSupportChat(user.userID)
            realtimeManager.deleteSupportChat(cardThreadId(user.userID))
            realtimeManager.deleteDiscount(user.userID)
            card?.let { realtimeManager.deleteCard(it.cardID) }
            repository.deleteUser(user)
            card?.let { repository.deleteCard(it.cardID) }
            addAuditLog("USER_DELETE", "Deleted user ${user.userID}")
        }
    }

    fun navigateTo(screen: String) {
        currentScreen = screen
        loginError = null
        if (screen == Screen.Welcome.route) {
            cardLookup = null
            startInRegistration = false
        }
    }

    fun exportToCsv(context: Context) {
        viewModelScope.launch {
            try {
                val users = allUsers.value
                val transactions = allTransactions.value
                val dir = context.getExternalFilesDir(null)
                val file = File(dir, "export_${System.currentTimeMillis()}.csv")
                FileWriter(file).use { writer ->
                    writer.append("USERS\nID,Name,Role\n")
                    users.forEach { writer.append("${it.userID},${it.name},${it.role}\n") }
                    writer.append("\nTRANSACTIONS\nID,UserID,Amount,Method,Time\n")
                    transactions.forEach { writer.append("${it.transactionID},${it.userID},${it.amount},${it.method},${it.timestamp}\n") }
                }
                adminStatus = "Exported to: ${file.absolutePath}"
            } catch (_: Exception) {
                adminStatus = "Export failed" 
            }
        }
    }

    fun refreshFromServer() {
        viewModelScope.launch {
            adminStatus = "Syncing..."
            adminStatus = "Sync complete"
        }
    }

    fun addUser(
        uid: String,
        name: String,
        balance: Double,
        role: String,
        pass: String,
        email: String = "",
        phone: String = "",
        passengerType: String = PassengerType.REGULAR,
        username: String = ""
    ) {
        viewModelScope.launch {
            val cleanUid = normalizeUid(uid)
            val cleanUsername = InputValidation.normalizeUsername(username)
            val userId = when {
                cleanUid.isNotBlank() -> cleanUid
                role == "OPERATOR" -> generateOperatorId()
                role == "LOADER" -> generateLoaderId()
                else -> "user_" + (1000..9999).random()
            }

            if (repository.getUserById(userId) != null) {
                adminStatus = "That UID is already in use."
                return@launch
            }
            if (cleanUsername.isNotBlank() && repository.getUserByUsername(cleanUsername) != null) {
                adminStatus = "That username is already taken."
                return@launch
            }
            // A card left behind by a deleted account can be used again
            repository.getCardById(userId)?.let { leftover ->
                val owner = repository.getUserById(leftover.userID)
                if (owner != null) {
                    adminStatus = "That card is registered to ${owner.name}."
                    return@launch
                }
                repository.deleteCard(leftover.cardID)
                realtimeManager.deleteCard(leftover.cardID)
            }

            val newUser = UserAccount(
                userID = userId,
                name = name,
                username = cleanUsername,
                role = role,
                password = SecurityUtils.hashPassword(pass),
                contactInfo = if (email.isNotBlank()) email else phone,
                balance = balance,
                passengerType = passengerType
            )
            repository.insertUser(newUser)
            realtimeManager.uploadUserAccount(newUser)

            if (role == "CLIENT" || cleanUid.isNotBlank()) {
                val newCard = RfidCard(cardID = if (cleanUid.isNotBlank()) cleanUid else userId, userID = userId)
                repository.insertCard(newCard)
                realtimeManager.uploadRfidCard(newCard)

                if (balance > 0) {
                    val depositTx = Transaction(userID = userId, amount = balance, method = "DEPOSIT", status = "COMPLETED")
                    val depositId = repository.insertTransaction(depositTx)
                    realtimeManager.uploadTransaction(depositTx.copy(transactionID = depositId))
                }
            }
            adminStatus = "User Added"
        }
    }

    fun clearStatus() { 
        paymentStatus = null
        scannedUser = null
        isProcessing = false 
    }

    fun generateDailyReports() {
        viewModelScope.launch {
            val txs = allTransactions.value.filter { it.method == "RFID" }
            txs.groupBy { it.driverID }.forEach { (driver, list) ->
                val report = IncomeReport(driverID = driver, totalAmount = list.sumOf { it.amount })
                repository.insertIncomeReport(report)
                realtimeManager.uploadIncomeReport(report)
            }
            adminStatus = "Reports Generated"
            addAuditLog("REPORT_GEN", "Generated daily income reports")
        }
    }

    fun getWeeklyProfit(driverId: String? = null): List<Pair<String, Double>> {
        val result = mutableListOf<Pair<String, Double>>()
        val transactions = allTransactions.value.filter { it.method == "RFID" && (driverId == null || it.driverID == driverId) }
        
        for (i in 0..6) {
            val calendar = Calendar.getInstance()
            calendar.add(Calendar.DAY_OF_YEAR, -i)
            
            calendar.set(Calendar.HOUR_OF_DAY, 0)
            calendar.set(Calendar.MINUTE, 0)
            calendar.set(Calendar.SECOND, 0)
            calendar.set(Calendar.MILLISECOND, 0)
            val start = calendar.timeInMillis
            
            calendar.set(Calendar.HOUR_OF_DAY, 23)
            calendar.set(Calendar.MINUTE, 59)
            calendar.set(Calendar.SECOND, 59)
            calendar.set(Calendar.MILLISECOND, 999)
            val end = calendar.timeInMillis
            
            val profit = transactions.filter { it.timestamp in start..end }.sumOf { it.amount }
            result.add(SimpleDateFormat("EEE", Locale.US).format(calendar.time) to profit)
        }
        return result.reversed()
    }

    fun getProfitHistory(driverId: String): List<Pair<String, Double>> {
        val transactions = allTransactions.value.filter { it.driverID == driverId && it.method == "RFID" }
        val dateFormat = SimpleDateFormat("MMM dd, yyyy", Locale.US)
        
        return transactions.groupBy { 
            val cal = Calendar.getInstance().apply { timeInMillis = it.timestamp }
            dateFormat.format(cal.time)
        }.map { (date, txs) -> 
            val maxTs = txs.maxOf { it.timestamp }
            Triple(date, txs.sumOf { it.amount }, maxTs)
        }
        .sortedByDescending { it.third }
        .map { it.first to it.second }
    }

    fun getDailyProfit(driverId: String): Double {
        val calendar = Calendar.getInstance()
        calendar.set(Calendar.HOUR_OF_DAY, 0)
        calendar.set(Calendar.MINUTE, 0)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        val todayStart = calendar.timeInMillis

        return allTransactions.value
            .filter { it.driverID == driverId && it.method == "RFID" && it.timestamp >= todayStart }
            .sumOf { it.amount }
    }
}
