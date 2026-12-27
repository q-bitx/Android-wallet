package org.qbitx.wallet.network

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.max

/** Shared by all calls from one client, including retries and wallet changes. */
internal class RpcScheduler(
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
    private val sleep: suspend (Long) -> Unit = { delay(it) }
) {
    private val mutex = Mutex()
    private var nextGlobal = 0L
    private var pausedUntil = 0L
    private val nextMethod = mutableMapOf<String, Long>()

    suspend fun acquire(method: String, waiting: (Long) -> Unit = {}) {
        while (true) {
            val wait = mutex.withLock {
                val current = now()
                val remaining = max(max(nextGlobal, pausedUntil), nextMethod[method] ?: 0L) - current
                if (remaining <= 0) {
                    nextGlobal = current + 450L
                    nextMethod[method] = current + interval(method)
                    0L
                } else remaining
            }
            if (wait == 0L) return
            waiting(wait)
            // Do not hold the lock while waiting: cheap calls can pass a slow method.
            sleep(wait.coerceAtMost(1000L))
        }
    }

    suspend fun pause(milliseconds: Long) = mutex.withLock {
        pausedUntil = max(pausedUntil, now() + milliseconds.coerceIn(1000L, 3_600_000L))
    }

    companion object {
        fun interval(method: String): Long = 61_000L / when (method) {
            "getblockchaininfo", "getblockcount", "getbestblockhash", "getblockhash" -> 30
            "getrawtransaction" -> 120
            "getblockheader", "gettxout", "getmempoolinfo", "decoderawtransaction", "validateaddress" -> 20
            "getrawmempool", "getnetworkinfo", "scantxoutset", "scanblocks" -> 10
            "estimatesmartfee", "createrawtransaction" -> 15
            "sendrawtransaction" -> 5
            else -> 10
        } + 1L
    }
}

class RpcThrottledException(val retrySeconds: Long) : RpcException("RPC rate limit reached. Please wait $retrySeconds seconds.")
