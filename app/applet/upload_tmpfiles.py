import urllib.request
import json
import os

filepath = "app/build/outputs/apk/debug/app-debug.apk"
if not os.path.exists(filepath):
    print("ERROR: APK not found")
    exit(1)

print("Starting upload of APK (size:", os.path.getsize(filepath), "bytes) to tmpfiles.org...")

url = "https://tmpfiles.org/api/v1/upload"
boundary = "----WebKitFormBoundary7MA4YWxkTrZu0gW"
body = bytearray()
body.extend(f"--{boundary}\r\n".encode())
body.extend(f'Content-Disposition: form-data; name="file"; filename="swift-v2.8-debug.apk"\r\n'.encode())
body.extend(b"Content-Type: application/vnd.android.package-archive\r\n\r\n")
with open(filepath, "rb") as f:
    body.extend(f.read())
body.extend(f"\r\n--{boundary}--\r\n".encode())

req = urllib.request.Request(url, data=body, method="POST")
req.add_header("Content-Type", f"multipart/form-data; boundary={boundary}")
req.add_header("User-Agent", "Mozilla/5.0")

try:
    with urllib.request.urlopen(req, timeout=90) as resp:
        res_text = resp.read().decode()
        res_data = json.loads(res_text)
        print("RESPONSE_JSON:", json.dumps(res_data))
        if res_data.get("status") == "success":
            orig_url = res_data["data"]["url"]
            # Convert https://tmpfiles.org/xxxxx/filename.apk to direct download https://tmpfiles.org/dl/xxxxx/filename.apk
            parts = orig_url.split("/")
            if len(parts) >= 4:
                # parts: ['', 'org', 'wMA27tQsdKUL', 'app-debug.apk'] or similar
                # tmpfiles direct download format: https://tmpfiles.org/dl/id/filename
                file_id = parts[-2]
                filename = parts[-1]
                direct_url = f"https://tmpfiles.org/dl/{file_id}/{filename}"
                print("DIRECT_URL:", direct_url)
        else:
            print("Upload failed status:", res_data)
except Exception as e:
    print("UPLOAD_ERROR:", str(e))
