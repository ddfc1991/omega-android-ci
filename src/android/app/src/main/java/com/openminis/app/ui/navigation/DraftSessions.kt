package com.openminis.app.ui.navigation

import java.util.UUID

/** Id for a chat that exists only on screen until its first message is sent. */
fun newDraftSessionId(): String = "__new__${UUID.randomUUID()}"

/** True for an id minted by [newDraftSessionId] (no database row yet). */
fun isDraftSessionId(id: String?): Boolean = id?.startsWith("__new__") == true
