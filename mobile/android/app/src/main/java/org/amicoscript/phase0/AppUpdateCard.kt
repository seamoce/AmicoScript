package org.amicoscript.phase0

internal sealed interface UpdateStatus {
    data object None : UpdateStatus
    data class Available(val version: Int) : UpdateStatus
    data object Downloading : UpdateStatus
    data object Downloaded : UpdateStatus
    data object Installing : UpdateStatus
}

internal enum class UpdateCard { Available, Downloading, ReadyWhileBusy, Ready, Installing }

internal fun updateCard(fromPlay: Boolean, status: UpdateStatus, postponed: Int, busy: Boolean): UpdateCard? =
    if (!fromPlay) null else when (status) {
        UpdateStatus.None -> null
        is UpdateStatus.Available -> UpdateCard.Available.takeIf { status.version > postponed }
        UpdateStatus.Downloading -> UpdateCard.Downloading
        UpdateStatus.Downloaded -> if (busy) UpdateCard.ReadyWhileBusy else UpdateCard.Ready
        UpdateStatus.Installing -> UpdateCard.Installing
    }
