package org.qbitx.wallet.network

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class RpcReadRetrier(private val scheduler: RpcScheduler, private val waiting: (Long) -> Unit) {
    suspend fun execute(method: String, http: () -> Triple<Int, String, String?>): Pair<Int, String> {
        var attempt = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            scheduler.acquire(method) { waiting((it + 999) / 1000) }
            waiting(0)
            val result = http()
            if (result.first != 429) return result.first to result.second
            val seconds = NodeRpcClient.retryAfterSeconds(result.third, (5L shl attempt.coerceAtMost(4)).coerceAtMost(60))
            scheduler.pause(seconds * 1000L)
            // Never replay creation/submission/signing or an unknown method.
            if (method !in READS) throw RpcThrottledException(seconds)
            attempt++
        }
    }

    companion object {
        private val READS = setOf("getblockchaininfo", "getblockcount", "getbestblockhash", "getblockhash",
            "getblockheader", "gettxout", "getrawtransaction", "getmempoolinfo", "getrawmempool",
            "getnetworkinfo", "validateaddress", "scantxoutset", "scanblocks", "estimatesmartfee")
    }
}
