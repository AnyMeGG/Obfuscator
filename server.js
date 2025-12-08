import express from "express";
import { obfuscateLua } from "./src/obfuscateLua.js";

const app = express();
const PORT = 3000;

const originalLua = `print("hello")`;

let obfuscatedScript = obfuscateLua(originalLua);

setInterval(() => {
  obfuscatedScript = obfuscateLua(originalLua);
  console.log("[+] Script re-obfuscated at", new Date().toLocaleTimeString());
}, 30000);

app.get("/raw/script", (req, res) => {
  res.setHeader("Content-Type", "text/plain");
  res.send(obfuscatedScript);
});

app.listen(PORT, () => {
  console.log(\`Server running at http://localhost:\${PORT}\`);
});
