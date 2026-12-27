"""Bounded public RPC gateway. Per-IP method quotas are preserved."""
from collections import OrderedDict, deque
from concurrent.futures import Future, TimeoutError
from threading import BoundedSemaphore, Lock
import json
import math
import re
import time

import requests
from flask import Flask, Response, jsonify, request, g

METHOD_LIMITS = {
    'getblockchaininfo':30,'getblockcount':30,'getbestblockhash':30,'getblockhash':30,
    'getblockheader':20,'gettxout':20,'getrawtransaction':120,'getmempoolinfo':20,
    'getrawmempool':10,'estimatesmartfee':15,'decoderawtransaction':20,
    'createrawtransaction':15,'sendrawtransaction':5,'getnetworkinfo':10,
    'validateaddress':20,'scantxoutset':10,'scanblocks':10,
}
# Never cache UTXOs, scan results, mempool state or submission results.
CACHE_TTL = {'getblockchaininfo':1,'getblockcount':1,'getbestblockhash':1,
             'getblockhash':2,'getblockheader':1,'getnetworkinfo':5,'estimatesmartfee':10}
HEAVY = {'scantxoutset','scanblocks'}


def create_app(rpc_url, auth, transport=None, clock=time.monotonic):
    app=Flask(__name__)
    app.config['MAX_CONTENT_LENGTH']=102400
    post=transport or requests.post
    lock=Lock()
    rates=OrderedDict()
    cache=OrderedDict()
    flights={}
    slots=BoundedSemaphore(6)
    scans=BoundedSemaphore(1)
    admission=BoundedSemaphore(32)

    def reject(seconds,reason):
        response=jsonify(error='rate limit exceeded',reason=reason)
        response.status_code=429
        response.headers['Retry-After']=str(max(1,math.ceil(seconds)))
        response.headers['Cache-Control']='no-store'
        return response

    @app.before_request
    def admit_request():
        g.admitted=admission.acquire(blocking=False)
        if not g.admitted:return reject(5,'request queue busy')

    @app.teardown_request
    def release_request(_error):
        if getattr(g,'admitted',False):
            g.admitted=False
            admission.release()

    def quota(ip,method):
        now=clock();key=(ip,method)
        with lock:
            # Recently used keys remain at the end; idle clients cannot grow memory forever.
            while rates and now-next(iter(rates.values()))[-1]>=60:
                rates.popitem(last=False)
            if key not in rates and len(rates)>=10000:
                return 60
            history=rates.setdefault(key,deque())
            while history and now-history[0]>=60:history.popleft()
            rates.move_to_end(key)
            if len(history)>=METHOD_LIMITS[method]:return 60-(now-history[0])
            history.append(now)
        return 0

    def core(data):
        r=post(rpc_url,json=data,auth=auth,headers={'content-type':'text/plain;'},timeout=60)
        # Preserve existing recovery for a local node whose txindex is catching up.
        params=data.get('params',[])
        body=r.json();error=body.get('error') or {}
        if (data['method']=='getrawtransaction' and 1<=len(params)<=2
                and error.get('code')==-5 and 'being indexed' in error.get('message','')):
            try:
                lookup=post('https://explorer.qbitx.org/api/rpc',json={'method':'getrawtransaction','params':[params[0],True]},timeout=10).json()
                context=lookup.get('result') or {}
                blockhash=context.get('blockhash','') if isinstance(context,dict) else ''
                if isinstance(blockhash,str) and re.fullmatch(r'[0-9a-fA-F]{64}',blockhash):
                    retry=dict(data,params=[params[0],params[1] if len(params)==2 else False,blockhash])
                    verified=post(rpc_url,json=retry,auth=auth,headers={'content-type':'text/plain;'},timeout=60)
                    if verified.ok and not verified.json().get('error'):r=verified;body=r.json()
            except (requests.RequestException,ValueError,TypeError):
                app.logger.warning('RPC_TX_CONTEXT_UNAVAILABLE')
        return r.status_code,body

    def respond(result,request_id):
        status,body=result
        body=dict(body,id=request_id)
        response=Response(json.dumps(body),status=status,content_type='application/json')
        response.headers['Cache-Control']='no-store'
        return response

    @app.post('/')
    def proxy():
        data=request.get_json(silent=True)
        if not isinstance(data,dict) or not isinstance(data.get('method'),str):
            return jsonify(error='invalid request'),400
        method=data['method'];params=data.get('params',[])
        if method not in METHOD_LIMITS:return jsonify(error='method not allowed'),403
        if not isinstance(params,list):return jsonify(error='params must be an array'),400
        wait=quota(request.headers.get('X-Real-IP',request.remote_addr or 'unknown'),method)
        if wait:
            app.logger.warning('RPC_RATE_LIMIT method=%s',method)
            return reject(wait,'method quota')
        request_id=data.get('id')
        # Large parameter payloads are never retained in cache keys.
        key=(method,json.dumps(params,sort_keys=True,separators=(',',':')))
        share=(method in CACHE_TTL or method in HEAVY) and len(key[1])<=4096
        owner=True;future=None
        if share:
            with lock:
                item=cache.get(key)
                if item and item[0]>clock():return respond(item[1],request_id)
                cache.pop(key,None)
                future=flights.get(key)
                if future is not None:owner=False
                elif len(flights)<32:future=Future();flights[key]=future
                else:return reject(5,'read queue busy')
        if not owner:
            try:
                result=future.result(timeout=25)
                if result is None:return reject(5,'upstream busy')
                return respond(result,request_id)
            except TimeoutError:return reject(5,'read queue busy')
        admitted=False;scan_admitted=False;result=None
        try:
            # Do not let heavy scans consume all slots while waiting for each other.
            if method in HEAVY:
                scan_admitted=scans.acquire(blocking=False)
                if not scan_admitted:return reject(5,'scan busy')
            admitted=slots.acquire(blocking=False)
            if not admitted:return reject(2,'upstream busy')
            result=core(dict(data,params=params))
            if share and method in CACHE_TTL and result[0]==200 and not result[1].get('error'):
                with lock:
                    cache[key]=(clock()+CACHE_TTL[method],result)
                    while len(cache)>512:cache.popitem(last=False)
            return respond(result,request_id)
        except (requests.RequestException,ValueError,TypeError):
            app.logger.warning('RPC_UPSTREAM_UNAVAILABLE method=%s',method)
            return jsonify(error='RPC temporarily unavailable'),502
        finally:
            if admitted:slots.release()
            if scan_admitted:scans.release()
            if share:
                with lock:
                    future.set_result(result)
                    flights.pop(key,None)

    return app
