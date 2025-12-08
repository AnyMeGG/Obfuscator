import { obfuscateLua } from "./obfuscateLua.js";

export async function getObfuscatedScript() {
  const res = await fetch("/raw/script");
  const txt = await res.text();

  if (txt === "CLIENT_GENERATION_REQUIRED") {
    const lua = await fetch("/obfuscated.lua").then(r => r.text());
    return obfuscateLua(lua);
  }

  return txt;
}
