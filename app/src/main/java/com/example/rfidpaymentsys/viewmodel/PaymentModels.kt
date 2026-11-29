package com.example.rfidpaymentsys.viewmodel

/** Result of tapping a card outside the operator terminal: its ID and who it belongs to (if anyone). */
data class CardLookup(
    val uid: String,
    val ownerName: String?,
    val timestamp: Long = System.currentTimeMillis()
)
