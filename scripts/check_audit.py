"""Diagnóstico: mede cada chamada do teste de integridade da auditoria (US-07)."""
import time

from smoke_iam import Account


def timed(admin, method, path, body=None):
    start = time.monotonic()
    try:
        code, payload = admin.call(method, path, body)
        print(f'{method:6} {path:40} -> {code}  {time.monotonic() - start:5.1f}s')
        return code, payload
    except Exception as why:
        print(f'{method:6} {path:40} -> {type(why).__name__}  {time.monotonic() - start:5.1f}s')
        return None, None


admin = Account('admin')
print('login admin:', admin.login())
for method in ('PUT', 'POST', 'DELETE', 'PATCH'):
    for path in ('/api/iam/admin/audit', '/api/iam/admin/audit/1'):
        timed(admin, method, path, {} if method != 'DELETE' else None)
code, check = timed(admin, 'GET', '/api/iam/admin/audit/verification')
print(check)