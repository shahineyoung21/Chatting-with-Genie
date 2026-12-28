import os
import json
import re
import subprocess
from http.server import BaseHTTPRequestHandler, HTTPServer
from google import genai

# ============================================================
# 1. إعدادات العفريت v2 (الذكاء الاصطناعي والذاكرة)
# ============================================================
MAX_STEPS = 10
MEMORY_FILE = "memory.md"

SYSTEM_PROMPT = """أنت "العفريت" — وكيل ذكاء اصطناعي مستقل، مهمتك إنجاز ما يُكلَّف به بصدق ودقة.
أجب في كل خطوة بصيغة JSON واحدة فقط بدون أي كلام خارجها:
{"thought": "تفكيرك", "tool": "اسم_الأداة", "input": "مدخل الأداة"}

الأدوات المتاحة:
- search: بحث في الإنترنت (input = كلمة البحث)
- python: تشغيل كود بايثون لحساب أو معالجة شيء (input = كود بايثون)
- finish: إنهاء المهمة وتقديم الإجابة النهائية (input = الرد الكامل للمستخدم)
"""

def read_memory():
    if os.path.exists(MEMORY_FILE):
        with open(MEMORY_FILE, "r", encoding="utf-8") as f:
            return f.read()
    return ""

def tool_search(query):
    try:
        from duckduckgo_search import DDGS
        results = []
        with DDGS() as ddgs:
            for r in ddgs.text(query, max_results=4):
                results.append(f"- {r['title']}: {r['body']}")
        return "\n".join(results) if results else "لا توجد نتائج."
    except Exception as e:
        return f"تعذر البحث: {e}"

def tool_python(code):
    try:
        proc = subprocess.run(["python", "-c", code], capture_output=True, text=True, timeout=20)
        return (proc.stdout + proc.stderr).strip()[:2000] or "(تم التنفيذ بدون مخرجات)"
    except Exception as e:
        return f"خطأ في الكود: {e}"

TOOLS = {"search": tool_search, "python": tool_python}

def call_llm(messages, api_key, model_name="gemini-3.5-flash"):
    client = genai.Client(api_key=api_key)
    history = "\n\n".join(f"[{m['role']}]: {m['content']}" for m in messages)
    for name in [model_name, "gemini-3.5-flash-lite", "gemini-3.8-flash"]:
        try:
            res = client.models.generate_content(model=name, contents=history)
            if res and res.text:
                return res.text
        except Exception:
            continue
    raise RuntimeError("فشل الاتصال بنماذج Gemini 3.5، تأكد من مفتاح الـ API والإنترنت.")

def parse_action(text):
    match = re.search(r"\{.*\}", text, re.DOTALL)
    if not match:
        return None
    try:
        return json.loads(match.group(0))
    except Exception:
        return None

def execute_agent(task, api_key):
    memory = read_memory()
    mem_text = f"\nذاكرتك السابقة:\n{memory[-1500:]}" if memory else ""
    messages = [
        {"role": "system", "content": SYSTEM_PROMPT},
        {"role": "user", "content": f"المهمة: {task}{mem_text}"}
    ]
    final_report = "لم أتمكن من إنهاء المهمة."
    for _ in range(MAX_STEPS):
        try:
            reply = call_llm(messages, api_key, "gemini-3.5-flash")
        except Exception as e:
            return f"⚠️ خطأ: {e}"
        
        action = parse_action(reply)
        if not action:
            messages.append({"role": "assistant", "content": reply})
            messages.append({"role": "user", "content": "أجب بصيغة JSON فقط."})
            continue
        
        tool = action.get("tool")
        inp = action.get("input", "")
        if tool == "finish":
            final_report = inp
            break
        elif tool in TOOLS:
            res = TOOLS[tool](inp)
            messages.append({"role": "assistant", "content": reply})
            messages.append({"role": "user", "content": f"نتيجة {tool}:\n{res}"})
            
    with open(MEMORY_FILE, "a", encoding="utf-8") as f:
        f.write(f"\n- مهمة: {task[:100]} -> تم الإنجاز.\n")
    return final_report

# ============================================================
# 2. واجهة الشات المدمجة (HTML)
# ============================================================
HTML_PAGE = """<!DOCTYPE html>
<html lang="ar" dir="rtl">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>Genie 3.5 — العفريت</title>
    <script src="https://cdn.tailwindcss.com"></script>
    <link href="https://googleapis.com" rel="stylesheet">
    <style>body { font-family: 'Cairo', sans-serif; background: #0f172a; color: #f8fafc; }</style>
</head>
<body class="h-screen flex flex-col justify-between">
    <header class="bg-slate-900 p-4 border-b border-slate-800 flex justify-between items-center">
        <div class="flex items-center gap-2">
            <span class="text-2xl">🧞</span>
            <div>
                <h1 class="font-bold text-lg">Genie (Gemini 3.5)</h1>
                <p class="text-xs text-slate-400">يعمل محلياً على موبايلك</p>
            </div>
        </div>
        <button onclick="toggleSettings()" class="bg-slate-800 px-3 py-2 rounded-xl text-sm">⚙ المفتاح</button>
    </header>

    <div id="settings-box" class="hidden bg-slate-900 p-4 border-b border-slate-800 space-y-3">
        <label class="block text-xs text-slate-300">ضع مفتاح Gemini API هنا:</label>
        <input type="password" id="api-key" placeholder="AIzaSy..." class="w-full bg-slate-950 border border-slate-700 rounded-xl p-2 text-sm text-left" dir="ltr">
        <button onclick="saveKey()" class="w-full bg-indigo-600 py-2 rounded-xl font-bold text-sm">حفظ المفتاح</button>
    </div>

    <div id="chat" class="flex-1 overflow-y-auto p-4 space-y-4">
        <div class="bg-slate-900 border border-slate-800 p-4 rounded-2xl text-center text-sm text-slate-300">
            أهلاً بك! اضغط على زر <b>⚙ المفتاح</b> بالأعلى وضع مفتاح Gemini، ثم اكتب طلبك بالأسفل.
        </div>
    </div>

    <form id="form" class="p-3 bg-slate-900 border-t border-slate-800 flex gap-2">
        <input type="text" id="input" placeholder="اكتب مهمتك للعفريت..." class="flex-1 bg-slate-950 border border-slate-700 rounded-xl px-3 py-2 text-sm focus:outline-none">
        <button type="submit" id="btn" class="bg-indigo-600 px-5 py-2 rounded-xl font-bold text-sm">إرسال</button>
    </form>

    <script>
        document.getElementById('api-key').value = localStorage.getItem('gemini_key') || '';
        function toggleSettings() { document.getElementById('settings-box').classList.toggle('hidden'); }
        function saveKey() {
            const k = document.getElementById('api-key').value.trim();
            if(k) { localStorage.setItem('gemini_key', k); alert('تم الحفظ!'); toggleSettings(); }
        }
        function addMsg(text, isUser) {
            const div = document.createElement('div');
            div.className = isUser ? 'bg-indigo-600 text-white p-3 rounded-2xl mr-auto max-w-[85%] text-sm' : 'bg-slate-900 border border-slate-800 p-3 rounded-2xl ml-auto max-w-[85%] text-sm whitespace-pre-line';
            div.innerText = text;
            document.getElementById('chat').appendChild(div);
            document.getElementById('chat').scrollTop = document.getElementById('chat').scrollHeight;
        }
        document.getElementById('form').onsubmit = async (e) => {
            e.preventDefault();
            const task = document.getElementById('input').value.trim();
            const key = localStorage.getItem('gemini_key');
            if(!task) return;
            if(!key) { alert('أدخل مفتاح API أولاً من زر المفتاح بالأعلى'); toggleSettings(); return; }
            
            addMsg(task, true);
            document.getElementById('input').value = '';
            const btn = document.getElementById('btn');
            btn.disabled = true; btn.innerText = 'جاري العمل...';

            try {
                const res = await fetch('/run', {
                    method: 'POST',
                    headers: {'Content-Type': 'application/json'},
                    body: JSON.stringify({task: task, api_key: key})
                });
                const data = await res.json();
                addMsg(data.report, false);
            } catch (err) {
                addMsg('حدث خطأ في الاتصال: ' + err.message, false);
            } finally {
                btn.disabled = false; btn.innerText = 'إرسال';
            }
        };
    </script>
</body>
</html>"""

# ============================================================
# 3. خادم مدمج في بايثون (بدون الحاجة لأي مكتبات خارجية)
# ============================================================
class GenieHandler(BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(200)
        self.send_header("Content-type", "text/html; charset=utf-8")
        self.end_headers()
        self.wfile.write(HTML_PAGE.encode("utf-8"))

    def do_POST(self):
        if self.path == "/run":
            length = int(self.headers.get("Content-Length", 0))
            body = json.loads(self.rfile.read(length).decode("utf-8"))
            report = execute_agent(body.get("task", ""), body.get("api_key", ""))
            
            self.send_response(200)
            self.send_header("Content-type", "application/json; charset=utf-8")
            self.end_headers()
            self.wfile.write(json.dumps({"report": report}, ensure_ascii=False).encode("utf-8"))

if __name__ == "__main__":
    server = HTTPServer(("127.0.0.1", 8000), GenieHandler)
    print("\n✅ العفريت شغال الآن! افتح متصفح Chrome على: http://127.0.0.1:8000\n")
    server.serve_forever()
    