import crypto from "crypto";

// random string
export function r(len = 8) {
  return crypto.randomBytes(len).toString("hex");
}

// base64 encode
export function b64(s) {
  return Buffer.from(s, "utf8").toString("base64");
}

// random junk statements
function junk() {
  const patterns = [
    `local _%v = "%s"`,
    `local _%v = %n`,
    `local function _%v() return "%s" end`,
    `if %n == %n then _%v = %n end`,
    `for _%v=%n,%n do _%v = _%v end`
  ];

  const p = patterns[Math.floor(Math.random() * patterns.length)];

  return p
    .replace(/%v/g, r(4))
    .replace(/%n/g, Math.floor(Math.random() * 50000))
    .replace(/%s/g, r(12));
}

// multi-layer encode
function deepEncode(lua) {
  let x = lua;
  const rounds = 3 + Math.floor(Math.random() * 3);
  for (let i = 0; i < rounds; i++) x = b64(x);
  return x;
}

// MAIN upgraded obfuscator
export function obfuscateLua(lua) {
  const encoded = deepEncode(lua);

  const A = r(6);
  const B = r(6);
  const C = r(6);
  const VM = r(12);
  const KEY = r(16);

  const junkBlock = Array.from({ length: 16 }, junk).join("\n");

  return `
-- ${r(32)}
${junkBlock}

local ${A} = "${encoded}"
local _k = "${KEY}"

local b='ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/'

-- VM Loader Layer
local function ${VM}(data)
  data = string.gsub(data, '[^'..b..'=]', '')
  local bit = ''
  for i in data:gmatch('.') do
      if i ~= '=' then
          local f = (b:find(i) - 1)
          for x=6,1,-1 do 
            bit = bit .. ((f >> (x - 1)) & 1 == 1 and '1' or '0')
          end
      end
  end

  local out = {}
  for c in bit:gmatch('%d%d%d%d%d%d%d%d') do
      out[#out+1] = string.char(tonumber(c,2))
  end

  return table.concat(out)
end

-- Decode layers
local ${B} = ${VM}(${A})
local ${C} = ${VM}(${B})
local final = ${VM}(${C})

load(final)()
-- ${r(64)}
`;
}
