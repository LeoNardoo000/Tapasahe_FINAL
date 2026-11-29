package com.example.rfidpaymentsys.data.model

/**
 * A client's request to top up through GCash. The client pays the loader's GCash account,
 * then the loader checks the payment and approves it, which adds the amount to the balance.
 */
data class TopUpRequest(
    val id: String = "",
    val userId: String = "",
    val userName: String = "",
    val amount: Double = 0.0,
    val senderNumber: String = "",   // the GCash number the client pays from, so the loader can match the payment
    val status: String = "PENDING",  // PENDING, APPROVED or REJECTED
    val createdAt: Long = System.currentTimeMillis(),
    val reviewedBy: String = "",
    val reviewedAt: Long = 0L
)

/** The loader's GCash account that clients pay into. Set by the loader. */
data class LoaderGcash(
    val name: String = "",
    val number: String = "",
    val updatedBy: String = "",
    val updatedAt: Long = 0L
)
