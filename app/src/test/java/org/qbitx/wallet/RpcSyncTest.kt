package org.qbitx.wallet

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.qbitx.wallet.network.*

class RpcSyncTest {
    @Test fun methodBudgetsStayBelowBothRollingQuotasAndGlobalRate() = runBlocking {
        for ((method,limit) in mapOf("getblockhash" to 30, "getrawtransaction" to 120, "gettxout" to 20, "scantxoutset" to 10)) {
            var now = 1L
            val scheduler = RpcScheduler({ now }, { now += it })
            val starts = mutableListOf<Long>()
            repeat(limit+3) { scheduler.acquire(method); starts += now }
            assertTrue(starts[limit] - starts[0] > 60_000)
            assertTrue(starts.zipWithNext().all { (a,b) -> b-a >= 450 })
        }
    }

    @Test fun sharedCooldownAppliesAcrossDifferentMethods() = runBlocking {
        var now=1L
        val scheduler=RpcScheduler({now},{now+=it})
        scheduler.pause(10_000)
        scheduler.acquire("getblockcount")
        assertTrue(now>=10_001)
        scheduler.acquire("getnetworkinfo")
        assertTrue(now>=10_451)
    }

    @Test fun read429AutomaticallyWaitsAndContinuesSameOperation() = runBlocking {
        var now=1L;var calls=0;var waiting=false
        val retry=RpcReadRetrier(RpcScheduler({now},{now+=it})){if(it>0) waiting=true}
        val response=retry.execute("getblockcount") {
            calls++
            if(calls==1) Triple(429,"limited","10") else Triple(200,"ok",null)
        }
        assertEquals(2,calls);assertEquals(200,response.first);assertTrue(now>=10_001);assertTrue(waiting)
    }

    @Test fun broadcastingCreationAndUnknownOperationsAreNeverReplayed() = runBlocking {
        for(method in listOf("sendrawtransaction","createrawtransaction","unknown")) {
            var calls=0;var now=1L
            val retry=RpcReadRetrier(RpcScheduler({now},{now+=it})){}
            try { retry.execute(method){calls++;Triple(429,"limited","5")};fail("Must report throttle") }
            catch(e:RpcThrottledException){ assertEquals(5L,e.retrySeconds) }
            assertEquals(1,calls)
        }
    }

    @Test fun unavailableResponsesAreNotRepeatedAndCancellationEscapes() = runBlocking {
        var calls=0;var now=1L
        val retry=RpcReadRetrier(RpcScheduler({now},{now+=it})){}
        assertEquals(502,retry.execute("getblockcount"){calls++;Triple(502,"offline",null)}.first)
        assertEquals(1,calls)
        try { retry.execute("getblockcount"){throw CancellationException("cancel")};fail("Cancellation swallowed") }
        catch(_:CancellationException){}
    }

    @Test fun retryHeaderIsBoundedAndFallbackHandlesHtml429() {
        assertEquals(60L,NodeRpcClient.retryAfterSeconds(null,60))
        assertEquals(1L,NodeRpcClient.retryAfterSeconds("0",10))
        assertEquals(3600L,NodeRpcClient.retryAfterSeconds("999999",10))
        assertEquals(5L,NodeRpcClient.retryAfterSeconds("invalid",5))
    }
}
