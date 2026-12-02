package it.finanze.app.security

/** Chiede impronta o PIN una sola volta per ogni blocco; [lockEpoch] cresce a ogni blocco. */
class AutoUnlock {
    private var ultimo = 0

    fun shouldPrompt(lockEpoch: Int): Boolean = lockEpoch > ultimo

    fun onPrompted(lockEpoch: Int) {
        ultimo = maxOf(ultimo, lockEpoch)
    }
}
