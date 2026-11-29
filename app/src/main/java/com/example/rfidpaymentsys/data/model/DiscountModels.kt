package com.example.rfidpaymentsys.data.model

/** Shown to a new discounted client right after registering. */
const val DISCOUNT_PENDING_NOTICE = "Your account is registered. Waiting for the discount approval."

/**
 * A client's request for a discounted fare (Student, PWD or Senior Citizen), checked by the admin
 * against a photo of the client's ID. PENDING -> APPROVED, or REJECTED (the client may send a new photo).
 */
data class DiscountRequest(
    val userId: String = "",
    val userName: String = "",
    val requestedType: String = "STUDENT",
    val status: String = "PENDING",
    val submittedAt: Long = System.currentTimeMillis(),
    val reviewedBy: String = "",
    val reviewedAt: Long = 0L,
    val note: String = ""
)
