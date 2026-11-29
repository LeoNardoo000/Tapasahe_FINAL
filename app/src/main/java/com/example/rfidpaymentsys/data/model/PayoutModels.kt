package com.example.rfidpaymentsys.data.model

/**
 * An operator's request to be paid their earnings.
 * PENDING (waiting for the admin) -> APPROVED (waiting for the loader to pay) -> PAID,
 * or REJECTED at either step, which returns the money to the operator's balance.
 */
data class PayoutRequest(
    val id: String = "",
    val operatorId: String = "",
    val operatorName: String = "",
    val amount: Double = 0.0,
    val method: String = "GCASH",       // GCASH (the loader sends it) or BOOTH (the loader hands over cash)
    val gcashName: String = "",
    val gcashNumber: String = "",
    val status: String = "PENDING",
    val createdAt: Long = System.currentTimeMillis(),
    val approvedBy: String = "",
    val approvedAt: Long = 0L,
    val paidBy: String = "",
    val paidAt: Long = 0L,
    val reference: String = "",
    val note: String = "",
    val reimbursedBy: String = "",      // booth payouts: set when the admin paid the loader back
    val reimbursedAt: Long = 0L
) {
    val isCash: Boolean get() = method == "BOOTH"
    val owedToLoader: Boolean get() = isCash && status == "PAID" && reimbursedAt == 0L
}

/** The admin's money check: what came in, where it is now, and what the loader should be holding. */
data class Reconciliation(
    val generatedAt: Long,
    // Money the loader received
    val boothCash: Double,
    val gcashReceived: Double,
    val paidToOperators: Double,
    val boothCashToday: Double,
    val gcashToday: Double,
    val paidToday: Double,
    val cashPaidOut: Double,
    val cashReimbursed: Double,
    // Checks that include older records
    val adminTopUps: Double,
    val startingDeposits: Double,
    val clientBalances: Double,
    val faresCollected: Double,
    val clientLegacyOut: Double,
    val operatorBalances: Double,
    val payoutsInProgress: Double,
    val operatorLegacyOut: Double
) {
    /**
     * Booth cash plus GCash received, minus every payout the loader handed over or sent,
     * plus what the admin already paid back for cash payouts.
     */
    val loaderShouldHold: Double get() = boothCash + gcashReceived - paidToOperators + cashReimbursed

    /** Cash payouts the loader gave out that the admin has not paid back yet. */
    val adminOwesLoader: Double get() = cashPaidOut - cashReimbursed

    /** Money loaded into client accounts minus what clients still hold and what they spent on fares. Should be 0. */
    val clientGap: Double get() =
        boothCash + gcashReceived + adminTopUps + startingDeposits - (clientBalances + faresCollected + clientLegacyOut)

    /** Fares collected minus what operators still hold, are owed in requests, or were paid. Should be 0. */
    val operatorGap: Double get() =
        faresCollected - (operatorBalances + payoutsInProgress + paidToOperators + operatorLegacyOut)
}
