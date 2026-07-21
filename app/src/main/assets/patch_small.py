import re
path = r"D:\trae_project\via_apk\app\src\main\java\com\viaimgdloader\MainActivity.kt"
with open(path, "r", encoding="utf-8") as f:
    content = f.read()
print("read ok", len(content))