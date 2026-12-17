package com.music.bitchord.data.listentogether.router

import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.listentogether.PartyPreview

/**
 * Turns a preview lookup into a router outcome, matching the existing client:
 * an empty preview (the old-server 404 fallback) or `no_such_party` means not
 * found; any other failure is a failed server. Never carries a message that
 * could name a server address or a code.
 */
fun previewOutcomeOf(result: Result<PartyPreview>): PreviewOutcome = result.fold(
    onSuccess = { preview ->
        if (preview.hostName.isBlank() && preview.memberCount == 0 && preview.members.isEmpty()) {
            PreviewOutcome.NotFound
        } else {
            PreviewOutcome.Found(
                hostName = preview.hostName.ifBlank { null },
                memberCount = preview.memberCount,
                isFull = preview.isFull,
            )
        }
    },
    onFailure = { error ->
        val party = error as? ListenTogether.PartyException
        when (party?.code) {
            "no_such_party" -> PreviewOutcome.NotFound
            null -> PreviewOutcome.Failed("failed")
            else -> PreviewOutcome.Failed(party.code)
        }
    },
)
