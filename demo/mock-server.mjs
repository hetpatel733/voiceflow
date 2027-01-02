// Local stand-in for the Gemini transcription endpoint. Ignores the audio, returns fixed text in native script.
import http from "node:http";
const SAY = { gu: "કેમ છો? આજે મીટિંગ છે.", hi: "आप कैसे हैं? आज मीटिंग है।" };
http.createServer((q, s) => {
  let b = ""; q.on("data", (d) => (b += d)).on("end", () => {
    let code = ""; try { code = JSON.parse(b).generation_config.transcription_config.language_codes[0]; } catch {}
    console.log(q.method, q.url, code, b.length);
    setTimeout(() => { s.setHeader("content-type", "application/json"); s.end(JSON.stringify({ status: "completed", outputs: [{ type: "text", text: SAY[code.slice(0, 2)] ?? SAY.gu }] })); }, 900);
  });
}).listen(8787, "127.0.0.1", () => console.log("mock ready"));
