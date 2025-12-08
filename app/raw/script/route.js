import fs from "fs";
import path from "path";
import { obfuscateLua } from "@/lib/obfuscateLua";

export async function GET() {
  try {
    const cachePath = path.join(process.cwd(), "cached_obfuscated.txt");

    if (fs.existsSync(cachePath)) {
      const x = fs.readFileSync(cachePath, "utf8");
      if (x.trim().length > 0) {
        return new Response(x, {
          status: 200,
          headers: { "Content-Type": "text/plain" }
        });
      }
    }

    const luaPath = path.join(process.cwd(), "obfuscated.lua");
    if (!fs.existsSync(luaPath)) {
      return new Response("CLIENT_GENERATION_REQUIRED", { status: 200 });
    }

    const raw = fs.readFileSync(luaPath, "utf8");

    const obfuscated = obfuscateLua(raw);

    try { fs.writeFileSync(cachePath, obfuscated); } catch {}

    return new Response(obfuscated, {
      status: 200,
      headers: { "Content-Type": "text/plain" }
    });

  } catch {
    return new Response("CLIENT_GENERATION_REQUIRED", { status: 200 });
  }
}
