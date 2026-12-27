import concurrent.futures
import json
import threading
import time
import unittest
from rpc_sync_proxy import create_app, METHOD_LIMITS


class Reply:
    def __init__(self,data,status=200):self.data=data;self.status_code=status;self.ok=status==200
    def json(self):return self.data


class GatewayTest(unittest.TestCase):
    def setUp(self):
        self.calls=[];self.now=[1000.]
        def post(url,**kw):
            self.calls.append((url,kw))
            return Reply({'id':kw['json'].get('id'),'result':42,'error':None})
        self.app=create_app('http://mock.invalid',('test','test'),post,lambda:self.now[0])
        self.client=self.app.test_client()
    def call(self,method='getblockcount',params=None,id=1,ip='198.51.100.1',client=None):
        return (client or self.client).post('/',json={'method':method,'params':params or [],'id':id},headers={'X-Real-IP':ip})
    def test_quotas_unchanged(self):
        self.assertEqual(METHOD_LIMITS['getrawtransaction'],120)
        self.assertEqual(METHOD_LIMITS['scantxoutset'],10)
        for i in range(30):self.assertEqual(self.call().status_code,200)
        r=self.call();self.assertEqual(r.status_code,429);self.assertEqual(r.headers['Retry-After'],'60')
        self.now[0]+=61;self.assertEqual(self.call().status_code,200)
    def test_ip_and_method_budgets_are_separate(self):
        for i in range(30):self.call()
        self.assertEqual(self.call(ip='other').status_code,200)
        self.assertEqual(self.call('getbestblockhash').status_code,200)
    def test_cache_rewrites_ids_but_not_node_data(self):
        first=self.call(id=1);second=self.call(id=99)
        self.assertEqual(first.json['id'],1);self.assertEqual(second.json['id'],99)
        self.assertEqual(len(self.calls),1)
        self.now[0]+=2;self.call();self.assertEqual(len(self.calls),2)
    def test_mutable_or_submission_results_not_cached(self):
        for method in ['gettxout','getrawtransaction','sendrawtransaction','scantxoutset']:
            before=len(self.calls);self.call(method);self.call(method)
            self.assertEqual(len(self.calls)-before,2)
    def test_cache_key_includes_params(self):
        self.call('getblockhash',[1]);self.call('getblockhash',[2]);self.assertEqual(len(self.calls),2)
    def test_rejects_unknown_and_malformed_without_upstream(self):
        for body in [[],None,{'method':{}},{'method':'stop'},{'method':'getblockcount','params':{}}]:
            r=self.client.post('/',json=body);self.assertIn(r.status_code,[400,403])
        self.assertFalse(self.calls)
    def test_size_limit_preserved(self):
        self.assertEqual(self.client.post('/',data='x'*102401,content_type='application/json').status_code,413)
        self.assertFalse(self.calls)
    def test_rpc_errors_not_cached(self):
        app=create_app('mock',None,lambda *a,**k:Reply({'error':{'code':-5},'result':None}))
        with app.test_client() as client:
            self.assertEqual(self.call(client=client).json['error']['code'],-5)
    def test_upstream_failure_is_sanitized(self):
        import requests
        def fail(*a,**kw):raise requests.Timeout('secret-credentials-should-not-leak')
        app=create_app('mock',None,fail)
        with app.test_client() as client:
            r=self.call(client=client)
            self.assertEqual(r.status_code,502);self.assertNotIn('secret',r.text)
    def test_heavy_calls_serialized_and_duplicate_is_shared(self):
        entered=threading.Event();release=threading.Event();count=[]
        def post(*a,**kw):
            count.append(kw);entered.set();release.wait(4)
            return Reply({'result':{'success':True},'error':None})
        app=create_app('mock',None,post)
        def invoke(params,id):
            with app.test_client() as client:return self.call('scantxoutset',params,id,client=client)
        with concurrent.futures.ThreadPoolExecutor(3) as pool:
            a=pool.submit(invoke,['start',['same']],1);self.assertTrue(entered.wait(2))
            b=pool.submit(invoke,['start',['same']],2)
            # Different scans must be rejected before entering Core.
            c=pool.submit(invoke,['start',['different']],3)
            self.assertEqual(c.result(2).status_code,429)
            time.sleep(.05);release.set()
            self.assertEqual(a.result(2).json['id'],1);self.assertEqual(b.result(2).json['id'],2)
            self.assertEqual(len(count),1)
    def test_normal_rpc_concurrency_is_bounded(self):
        release=threading.Event();condition=threading.Condition();count=[0]
        def post(*a,**k):
            with condition:count[0]+=1;condition.notify_all()
            release.wait(4);return Reply({'result':1,'error':None})
        app=create_app('mock',None,post)
        def invoke(i):
            with app.test_client() as client:return self.call('getrawtransaction',[str(i)],client=client)
        with concurrent.futures.ThreadPoolExecutor(7) as pool:
            tasks=[pool.submit(invoke,i) for i in range(6)]
            with condition:self.assertTrue(condition.wait_for(lambda:count[0]==6,timeout=2))
            try:self.assertEqual(pool.submit(invoke,7).result(2).status_code,429)
            finally:release.set()
            self.assertTrue(all(f.result(2).status_code==200 for f in tasks))
    def test_context_recovery_verifies_against_local_core(self):
        calls=[];h='a'*64
        def post(url,**kw):
            calls.append((url,kw))
            if len(calls)==1:return Reply({'error':{'code':-5,'message':'being indexed'},'result':None},500)
            if len(calls)==2:return Reply({'result':{'blockhash':h}})
            return Reply({'result':{'txid':'test'},'error':None})
        app=create_app('mock-local',('test','test'),post)
        with app.test_client() as client:
            self.assertEqual(self.call('getrawtransaction',['test',True],client=client).status_code,200)
        self.assertEqual(calls[-1][0],'mock-local')
        self.assertEqual(calls[-1][1]['json']['params'],['test',True,h])

if __name__=='__main__':unittest.main(verbosity=2)
