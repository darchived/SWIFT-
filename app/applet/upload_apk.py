import urllib.request
import json
import os

filepath = "app/build/outputs/apk/debug/app-debug.apk"
if not os.path.exists(filepath):
    print("APK not found")
    exit(1)

print("Uploading APK size:", os.path.getsize(filepath))

url = "https://file.io"
boundary = "----WebKitFormBoundary7MA4YWxkTrZu0gW"
body = bytearray()
body.extend(f"--{boundary}\r\n".encode())
body.extend(f'Content-Disposition: form-data; name="file"; filename="swift-debug.apk"\r\n'.encode())
body.extend(b"Content-Type: application/vnd.android.package-archive\r\n\r\n")
with open(filepath, "rb") as f:
    body.extend(f.read())
body.extend(f"\r\n--{boundary}--\r\n".encode())

req = urllib.request.Request(url, data=body, method="POST")
req.add_header("Content-Type", f"multipart/form-data; boundary={boundary}")

try:
    with urllib.request.urlopen(req, timeout=30) as resp:
        res_data = json.loads(resp.read().decode())
        print("SUCCESS:", json.dumps(res_data))
except Exception as e:
    print("ERROR:", str(e))
