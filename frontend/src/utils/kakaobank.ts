/**
 * 카카오뱅크 거래내역(.xlsx) 로컬 전용 복호화 및 파싱 유틸.
 * 비밀번호와 원본 파일은 절대 서버로 전송하지 않고 브라우저 메모리에서만 처리한다.
 */
import type { Category, ImportCandidateRow } from '../types/domain';

async function sha256Hex(input: string): Promise<string> {
  const data = new TextEncoder().encode(input);
  if (typeof crypto !== 'undefined' && crypto.subtle) {
    const hashBuf = await crypto.subtle.digest('SHA-256', data);
    return Array.from(new Uint8Array(hashBuf))
      .map((b) => b.toString(16).padStart(2, '0'))
      .join('');
  }
  // Fallback deterministic digest only when SubtleCrypto is unavailable
  let h = 5381;
  for (let i = 0; i < input.length; i += 1) {
    h = ((h << 5) + h + input.charCodeAt(i)) >>> 0;
  }
  return `fallback_${h.toString(16)}_${input.length}`;
}

function sha1(bytes: Uint8Array): Uint8Array {
  const len = bytes.length;
  const bitLen = len * 8;
  const paddedLen = Math.ceil((len + 9) / 64) * 64;
  const buf = new Uint8Array(paddedLen);
  buf.set(bytes);
  buf[len] = 0x80;
  const dv = new DataView(buf.buffer);
  dv.setUint32(paddedLen - 8, Math.floor(bitLen / 0x100000000), false);
  dv.setUint32(paddedLen - 4, bitLen >>> 0, false);

  let h0 = 0x67452301;
  let h1 = 0xefcdab89;
  let h2 = 0x98badcfe;
  let h3 = 0x10325476;
  let h4 = 0xc3d2e1f0;
  const w = new Int32Array(80);

  for (let i = 0; i < paddedLen; i += 64) {
    for (let j = 0; j < 16; j += 1) w[j] = dv.getInt32(i + j * 4, false);
    for (let j = 16; j < 80; j += 1) {
      const n = w[j - 3] ^ w[j - 8] ^ w[j - 14] ^ w[j - 16];
      w[j] = (n << 1) | (n >>> 31);
    }
    let a = h0;
    let b = h1;
    let c = h2;
    let d = h3;
    let e = h4;
    for (let j = 0; j < 80; j += 1) {
      let f: number;
      let k: number;
      if (j < 20) {
        f = (b & c) | (~b & d);
        k = 0x5a827999;
      } else if (j < 40) {
        f = b ^ c ^ d;
        k = 0x6ed9eba1;
      } else if (j < 60) {
        f = (b & c) | (b & d) | (c & d);
        k = 0x8f1bbcdc;
      } else {
        f = b ^ c ^ d;
        k = 0xca62c1d6;
      }
      const temp = (((a << 5) | (a >>> 27)) + f + e + k + w[j]) | 0;
      e = d;
      d = c;
      c = (b << 30) | (b >>> 2);
      b = a;
      a = temp;
    }
    h0 = (h0 + a) | 0;
    h1 = (h1 + b) | 0;
    h2 = (h2 + c) | 0;
    h3 = (h3 + d) | 0;
    h4 = (h4 + e) | 0;
  }

  const out = new Uint8Array(20);
  const odv = new DataView(out.buffer);
  odv.setInt32(0, h0, false);
  odv.setInt32(4, h1, false);
  odv.setInt32(8, h2, false);
  odv.setInt32(12, h3, false);
  odv.setInt32(16, h4, false);
  return out;
}

function concatBytes(a: Uint8Array, b: Uint8Array): Uint8Array {
  const out = new Uint8Array(a.length + b.length);
  out.set(a, 0);
  out.set(b, a.length);
  return out;
}

function u32le(val: number): Uint8Array {
  const out = new Uint8Array(4);
  new DataView(out.buffer).setUint32(0, val >>> 0, true);
  return out;
}

function utf16leBytes(str: string): Uint8Array {
  const out = new Uint8Array(str.length * 2);
  for (let i = 0; i < str.length; i += 1) {
    const code = str.charCodeAt(i);
    out[i * 2] = code & 0xff;
    out[i * 2 + 1] = (code >>> 8) & 0xff;
  }
  return out;
}

function base64ToBytes(b64: string): Uint8Array {
  const bin = atob(b64);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i += 1) out[i] = bin.charCodeAt(i);
  return out;
}

function equalBytes(a: Uint8Array, b: Uint8Array, len: number): boolean {
  if (a.length < len || b.length < len) return false;
  for (let i = 0; i < len; i += 1) {
    if (a[i] !== b[i]) return false;
  }
  return true;
}

const SBOX = new Uint8Array([
  0x63,0x7c,0x77,0x7b,0xf2,0x6b,0x6f,0xc5,0x30,0x01,0x67,0x2b,0xfe,0xd7,0xab,0x76,
  0xca,0x82,0xc9,0x7d,0xfa,0x59,0x47,0xf0,0xad,0xd4,0xa2,0xaf,0x9c,0xa4,0x72,0xc0,
  0xb7,0xfd,0x93,0x26,0x36,0x3f,0xf7,0xcc,0x34,0xa5,0xe5,0xf1,0x71,0xd8,0x31,0x15,
  0x04,0xc7,0x23,0xc3,0x18,0x96,0x05,0x9a,0x07,0x12,0x80,0xe2,0xeb,0x27,0xb2,0x75,
  0x09,0x83,0x2c,0x1a,0x1b,0x6e,0x5a,0xa0,0x52,0x3b,0xd6,0xb3,0x29,0xe3,0x2f,0x84,
  0x53,0xd1,0x00,0xed,0x20,0xfc,0xb1,0x5b,0x6a,0xcb,0xbe,0x39,0x4a,0x4c,0x58,0xcf,
  0xd0,0xef,0xaa,0xfb,0x43,0x4d,0x33,0x85,0x45,0xf9,0x02,0x7f,0x50,0x3c,0x9f,0xa8,
  0x51,0xa3,0x40,0x8f,0x92,0x9d,0x38,0xf5,0xbc,0xb6,0xda,0x21,0x10,0xff,0xf3,0xd2,
  0xcd,0x0c,0x13,0xec,0x5f,0x97,0x44,0x17,0xc4,0xa7,0x7e,0x3d,0x64,0x5d,0x19,0x73,
  0x60,0x81,0x4f,0xdc,0x22,0x2a,0x90,0x88,0x46,0xee,0xb8,0x14,0xde,0x5e,0x0b,0xdb,
  0xe0,0x32,0x3a,0x0a,0x49,0x06,0x24,0x5c,0xc2,0xd3,0xac,0x62,0x91,0x95,0xe4,0x79,
  0xe7,0xc8,0x37,0x6d,0x8d,0xd5,0x4e,0xa9,0x6c,0x56,0xf4,0xea,0x65,0x7a,0xae,0x08,
  0xba,0x78,0x25,0x2e,0x1c,0xa6,0xb4,0xc6,0xe8,0xdd,0x74,0x1f,0x4b,0xbd,0x8b,0x8a,
  0x70,0x3e,0xb5,0x66,0x48,0x03,0xf6,0x0e,0x61,0x35,0x57,0xb9,0x86,0xc1,0x1d,0x9e,
  0xe1,0xf8,0x98,0x11,0x69,0xd9,0x8e,0x94,0x9b,0x1e,0x87,0xe9,0xce,0x55,0x28,0xdf,
  0x8c,0xa1,0x89,0x0d,0xbf,0xe6,0x42,0x68,0x41,0x99,0x2d,0x0f,0xb0,0x54,0xbb,0x16,
]);
const INV_SBOX = new Uint8Array(256);
for (let i = 0; i < 256; i += 1) INV_SBOX[SBOX[i]] = i;
const RCON = [0, 1, 2, 4, 8, 16, 32, 64, 128, 27, 54];

function xtime(a: number): number {
  return ((a << 1) ^ (a & 0x80 ? 0x1b : 0)) & 0xff;
}
function gmul(a: number, b: number): number {
  let p = 0;
  let aa = a;
  let bb = b;
  for (let i = 0; i < 8; i += 1) {
    if (bb & 1) p ^= aa;
    aa = xtime(aa);
    bb >>>= 1;
  }
  return p;
}

function expandKey(key: Uint8Array) {
  const Nk = key.length / 4;
  const Nr = Nk + 6;
  const w = new Uint8Array(16 * (Nr + 1));
  w.set(key);
  let i = Nk;
  const tmp = new Uint8Array(4);
  while (i < 4 * (Nr + 1)) {
    for (let j = 0; j < 4; j += 1) tmp[j] = w[(i - 1) * 4 + j];
    if (i % Nk === 0) {
      const t = tmp[0];
      tmp[0] = SBOX[tmp[1]] ^ RCON[i / Nk];
      tmp[1] = SBOX[tmp[2]];
      tmp[2] = SBOX[tmp[3]];
      tmp[3] = SBOX[t];
    } else if (Nk > 6 && i % Nk === 4) {
      for (let j = 0; j < 4; j += 1) tmp[j] = SBOX[tmp[j]];
    }
    for (let j = 0; j < 4; j += 1) w[i * 4 + j] = w[(i - Nk) * 4 + j] ^ tmp[j];
    i += 1;
  }
  return { w, Nr };
}

function invCipherBlock(block: Uint8Array, w: Uint8Array, Nr: number): Uint8Array {
  const s = new Uint8Array(block);
  const addRk = (r: number) => {
    for (let i = 0; i < 16; i += 1) s[i] ^= w[r * 16 + i];
  };
  const invShiftSub = () => {
    const t = new Uint8Array(16);
    t[0]=INV_SBOX[s[0]]; t[1]=INV_SBOX[s[13]]; t[2]=INV_SBOX[s[10]]; t[3]=INV_SBOX[s[7]];
    t[4]=INV_SBOX[s[4]]; t[5]=INV_SBOX[s[1]]; t[6]=INV_SBOX[s[14]]; t[7]=INV_SBOX[s[11]];
    t[8]=INV_SBOX[s[8]]; t[9]=INV_SBOX[s[5]]; t[10]=INV_SBOX[s[2]]; t[11]=INV_SBOX[s[15]];
    t[12]=INV_SBOX[s[12]]; t[13]=INV_SBOX[s[9]]; t[14]=INV_SBOX[s[6]]; t[15]=INV_SBOX[s[3]];
    s.set(t);
  };
  const invMixCols = () => {
    for (let c = 0; c < 4; c += 1) {
      const i = c * 4;
      const a0 = s[i], a1 = s[i+1], a2 = s[i+2], a3 = s[i+3];
      s[i] = gmul(a0,14)^gmul(a1,11)^gmul(a2,13)^gmul(a3,9);
      s[i+1] = gmul(a0,9)^gmul(a1,14)^gmul(a2,11)^gmul(a3,13);
      s[i+2] = gmul(a0,13)^gmul(a1,9)^gmul(a2,14)^gmul(a3,11);
      s[i+3] = gmul(a0,11)^gmul(a1,13)^gmul(a2,9)^gmul(a3,14);
    }
  };
  addRk(Nr);
  for (let r = Nr - 1; r >= 1; r -= 1) {
    invShiftSub();
    addRk(r);
    invMixCols();
  }
  invShiftSub();
  addRk(0);
  return s;
}

function aesDecryptCbcPure(keyBytes: Uint8Array, ivBytes: Uint8Array, dataBytes: Uint8Array): Uint8Array {
  const { w, Nr } = expandKey(keyBytes);
  const out = new Uint8Array(dataBytes.length);
  let prev = ivBytes;
  for (let off = 0; off < dataBytes.length; off += 16) {
    const cipherBlock = dataBytes.subarray(off, off + 16);
    const dec = invCipherBlock(cipherBlock, w, Nr);
    for (let i = 0; i < 16; i += 1) out[off + i] = dec[i] ^ prev[i];
    prev = cipherBlock;
  }
  return out;
}

function readOle2Streams(arrayBuffer: ArrayBuffer): Record<string, Uint8Array> {
  const u8 = new Uint8Array(arrayBuffer);
  const dv = new DataView(arrayBuffer);
  const magic = [0xd0, 0xcf, 0x11, 0xe0, 0xa1, 0xb1, 0x1a, 0xe1];
  for (let i = 0; i < 8; i += 1) {
    if (u8[i] !== magic[i]) throw new Error('OLE2 암호화 엑셀 파일 형식이 아닙니다.');
  }
  const sectorSize = 1 << dv.getUint16(30, true);
  const miniSectorSize = 1 << dv.getUint16(32, true);
  const numFatSectors = dv.getUint32(44, true);
  const firstDirSector = dv.getUint32(48, true);
  const miniStreamCutoff = dv.getUint32(56, true);
  const firstMiniFatSector = dv.getUint32(60, true);
  const numMiniFatSectors = dv.getUint32(64, true);
  const firstDifatSector = dv.getUint32(68, true);

  const difat: number[] = [];
  for (let i = 0; i < 109 && difat.length < numFatSectors; i += 1) {
    const s = dv.getUint32(76 + i * 4, true);
    if (s < 0xfffffffc) difat.push(s);
  }
  let difatSec = firstDifatSector;
  while (difatSec < 0xfffffffc && difat.length < numFatSectors) {
    const off = (difatSec + 1) * sectorSize;
    const count = sectorSize / 4 - 1;
    for (let i = 0; i < count && difat.length < numFatSectors; i += 1) {
      const s = dv.getUint32(off + i * 4, true);
      if (s < 0xfffffffc) difat.push(s);
    }
    difatSec = dv.getUint32(off + count * 4, true);
  }
  const fat: number[] = [];
  for (const s of difat) {
    const off = (s + 1) * sectorSize;
    for (let i = 0; i < sectorSize / 4; i += 1) fat.push(dv.getUint32(off + i * 4, true));
  }
  const readChain = (start: number): Uint8Array => {
    const chunks: Uint8Array[] = [];
    let total = 0;
    let s = start;
    let guard = 0;
    while (s < 0xfffffffc && guard++ < fat.length + 10) {
      const off = (s + 1) * sectorSize;
      const chunk = u8.subarray(off, off + sectorSize);
      chunks.push(chunk);
      total += chunk.length;
      s = fat[s];
    }
    const out = new Uint8Array(total);
    let pos = 0;
    for (const c of chunks) {
      out.set(c, pos);
      pos += c.length;
    }
    return out;
  };
  const dirBytes = readChain(firstDirSector);
  const dirDv = new DataView(dirBytes.buffer, dirBytes.byteOffset, dirBytes.byteLength);
  const entries: Array<{ name: string; objType: number; startSec: number; size: number }> = [];
  for (let i = 0; i + 128 <= dirBytes.length; i += 128) {
    const nameLen = dirDv.getUint16(i + 64, true);
    if (nameLen === 0) continue;
    let name = '';
    for (let j = 0; j < nameLen - 2; j += 2) name += String.fromCharCode(dirDv.getUint16(i + j, true));
    const objType = dirBytes[i + 66];
    const startSec = dirDv.getUint32(i + 116, true);
    const sizeLow = dirDv.getUint32(i + 120, true);
    const sizeHigh = sectorSize === 512 ? 0 : dirDv.getUint32(i + 124, true);
    entries.push({ name, objType, startSec, size: sizeLow + sizeHigh * 0x100000000 });
  }
  const root = entries[0];
  const miniStream = root && root.startSec < 0xfffffffc ? readChain(root.startSec).subarray(0, root.size) : new Uint8Array(0);
  const miniFat: number[] = [];
  if (firstMiniFatSector < 0xfffffffc && numMiniFatSectors > 0) {
    const mfBytes = readChain(firstMiniFatSector);
    const mfDv = new DataView(mfBytes.buffer, mfBytes.byteOffset, mfBytes.byteLength);
    for (let i = 0; i + 4 <= mfBytes.length; i += 4) miniFat.push(mfDv.getUint32(i, true));
  }
  const readMiniChain = (start: number, size: number): Uint8Array => {
    const out = new Uint8Array(size);
    let pos = 0;
    let s = start;
    let guard = 0;
    while (s < 0xfffffffc && pos < size && guard++ < miniFat.length + 10) {
      const off = s * miniSectorSize;
      const take = Math.min(miniSectorSize, size - pos);
      out.set(miniStream.subarray(off, off + take), pos);
      pos += take;
      s = miniFat[s];
    }
    return out;
  };
  const streams: Record<string, Uint8Array> = {};
  for (const e of entries) {
    if (e.objType === 2) {
      streams[e.name] = e.size < miniStreamCutoff ? readMiniChain(e.startSec, e.size) : readChain(e.startSec).subarray(0, e.size);
    }
  }
  return streams;
}

async function decryptAgileXlsx(arrayBuffer: ArrayBuffer, password: string): Promise<ArrayBuffer> {
  const streams = readOle2Streams(arrayBuffer);
  const encInfo = streams['EncryptionInfo'];
  const pkg = streams['EncryptedPackage'];
  if (!encInfo || !pkg) throw new Error('암호화 정보(EncryptionInfo)를 찾을 수 없습니다.');
  const eiDv = new DataView(encInfo.buffer, encInfo.byteOffset, encInfo.byteLength);
  const verMajor = eiDv.getUint16(0, true);
  const verMinor = eiDv.getUint16(2, true);
  if (!(verMajor === 4 && verMinor === 4)) {
    throw new Error(`지원하지 않는 암호화 버전입니다 (${verMajor}.${verMinor}).`);
  }
  const xmlText = new TextDecoder('utf-8').decode(encInfo.subarray(8));
  const doc = new DOMParser().parseFromString(xmlText, 'application/xml');
  const keyDataEl = doc.getElementsByTagName('keyData')[0];
  const encKeyEl = doc.getElementsByTagNameNS('*', 'encryptedKey')[0] || doc.getElementsByTagName('p:encryptedKey')[0];
  if (!keyDataEl || !encKeyEl) throw new Error('엑셀 암호화 메타데이터를 읽을 수 없습니다.');

  const spinCount = parseInt(encKeyEl.getAttribute('spinCount') || '0', 10);
  const salt = base64ToBytes(encKeyEl.getAttribute('saltValue') || '');
  const keyBits = parseInt(encKeyEl.getAttribute('keyBits') || '128', 10);
  const hashAlg = (encKeyEl.getAttribute('hashAlgorithm') || 'SHA1').toUpperCase();
  if (hashAlg !== 'SHA1') throw new Error(`지원하지 않는 해시 알고리즘입니다 (${hashAlg}).`);

  let h = sha1(concatBytes(salt, utf16leBytes(password)));
  for (let i = 0; i < spinCount; i += 1) h = sha1(concatBytes(u32le(i), h));
  const cb = keyBits / 8;
  const deriveKey = (blockKey: number[]) => {
    const d = sha1(concatBytes(h, new Uint8Array(blockKey)));
    const out = new Uint8Array(cb);
    out.fill(0x36);
    out.set(d.subarray(0, Math.min(d.length, cb)));
    return out;
  };
  const vhi = aesDecryptCbcPure(deriveKey([0xfe,0xa7,0xd2,0x76,0x3b,0x4b,0x9e,0x79]), salt, base64ToBytes(encKeyEl.getAttribute('encryptedVerifierHashInput') || ''));
  const vhv = aesDecryptCbcPure(deriveKey([0xd7,0xaa,0x0f,0x6d,0x30,0x61,0x34,0x4e]), salt, base64ToBytes(encKeyEl.getAttribute('encryptedVerifierHashValue') || ''));
  const calcHash = sha1(vhi);
  if (!equalBytes(vhv, calcHash, calcHash.length)) throw new Error('비밀번호가 올바르지 않습니다.');

  const secretKeyFull = aesDecryptCbcPure(deriveKey([0x14,0x6e,0x0b,0xe7,0xab,0xac,0xd0,0xd6]), salt, base64ToBytes(encKeyEl.getAttribute('encryptedKeyValue') || ''));
  const secretKey = secretKeyFull.subarray(0, cb);
  const pkgDv = new DataView(pkg.buffer, pkg.byteOffset, pkg.byteLength);
  const totalSize = pkgDv.getUint32(0, true) + pkgDv.getUint32(4, true) * 0x100000000;
  const kdSalt = base64ToBytes(keyDataEl.getAttribute('saltValue') || '');
  const kdBlockSize = parseInt(keyDataEl.getAttribute('blockSize') || '16', 10);
  const encData = pkg.subarray(8);
  const out = new Uint8Array(encData.length);
  for (let idx = 0; idx < Math.ceil(encData.length / 4096); idx += 1) {
    const start = idx * 4096;
    const end = Math.min(start + 4096, encData.length);
    const iv = sha1(concatBytes(kdSalt, u32le(idx))).subarray(0, kdBlockSize);
    out.set(aesDecryptCbcPure(secretKey, iv, encData.subarray(start, end)), start);
  }
  return out.subarray(0, totalSize).buffer;
}

async function unzipFiles(arrayBuffer: ArrayBuffer) {
  const u8 = new Uint8Array(arrayBuffer);
  const dv = new DataView(arrayBuffer);
  let eocdOffset = -1;
  for (let i = u8.length - 22; i >= Math.max(0, u8.length - 65557); i -= 1) {
    if (dv.getUint32(i, true) === 0x06054b50) {
      eocdOffset = i;
      break;
    }
  }
  if (eocdOffset === -1) throw new Error('복호화된 XLSX(ZIP) 구조를 읽을 수 없습니다.');
  const totalEntries = dv.getUint16(eocdOffset + 10, true);
  const cdOffset = dv.getUint32(eocdOffset + 16, true);
  const decoder = new TextDecoder('utf-8');
  const files: Record<string, { method: number; compData: Uint8Array }> = {};
  let pos = cdOffset;
  for (let i = 0; i < totalEntries; i += 1) {
    if (dv.getUint32(pos, true) !== 0x02014b50) break;
    const method = dv.getUint16(pos + 10, true);
    const compSize = dv.getUint32(pos + 20, true);
    const nameLen = dv.getUint16(pos + 28, true);
    const extraLen = dv.getUint16(pos + 30, true);
    const commentLen = dv.getUint16(pos + 32, true);
    const localOffset = dv.getUint32(pos + 42, true);
    const name = decoder.decode(u8.subarray(pos + 46, pos + 46 + nameLen));
    pos += 46 + nameLen + extraLen + commentLen;
    if (name.endsWith('/') || dv.getUint32(localOffset, true) !== 0x04034b50) continue;
    const lNameLen = dv.getUint16(localOffset + 26, true);
    const lExtraLen = dv.getUint16(localOffset + 28, true);
    const dataStart = localOffset + 30 + lNameLen + lExtraLen;
    files[name] = { method, compData: u8.subarray(dataStart, dataStart + compSize) };
  }
  return {
    list: () => Object.keys(files),
    async readText(name: string): Promise<string | null> {
      const entry = files[name];
      if (!entry) return null;
      if (entry.method === 0) return decoder.decode(entry.compData);
      if (entry.method === 8) {
        if (typeof DecompressionStream === 'undefined') {
          throw new Error('현재 브라우저가 DecompressionStream을 지원하지 않습니다.');
        }
        const ds = new DecompressionStream('deflate-raw');
        const writer = ds.writable.getWriter();
        await writer.write(new Uint8Array(entry.compData));
        await writer.close();
        const buf = await new Response(ds.readable).arrayBuffer();
        return decoder.decode(buf);
      }
      throw new Error(`지원하지 않는 압축 방식입니다 (${entry.method}).`);
    },
  };
}

function colLettersToIndex(ref: string | null): number {
  const m = /^([A-Z]+)/i.exec(ref || '');
  if (!m) return -1;
  let idx = 0;
  for (let i = 0; i < m[1].length; i += 1) idx = idx * 26 + (m[1].toUpperCase().charCodeAt(i) - 64);
  return idx - 1;
}

function guessCategoryId(categories: Category[], txType: 'INCOME' | 'EXPENSE', txKind: string, title: string): string | null {
  const cats = categories.filter((c) => c.txType === txType);
  const findByName = (names: string[]) => {
    for (const name of names) {
      const found = cats.find((c) => c.name === name);
      if (found) return found.id;
    }
    return cats[0]?.id ?? null;
  };
  const t = `${txKind} ${title}`.toLowerCase();
  if (txType === 'INCOME') {
    if (t.includes('이자') || t.includes('캐시백')) return findByName(['금융수익', '부수입', '기타']);
    if (t.includes('급여') || t.includes('월급')) return findByName(['월급', '기타']);
    return findByName(['기타', '용돈', '부수입']);
  }
  if (/스타벅스|투썸|이디야|메가|컴포즈|빽다방|카페|커피|베이커리|디저트/.test(t)) return findByName(['카페·간식', '식비', '기타']);
  if (/배달|우아한형제|쿠팡이츠|요기요|식당|김밥|버거|맥도날드|롯데리아|gs25|cu|씨유|세븐일레븐|이마트24|마트|편의점/.test(t)) return findByName(['식비', '기타']);
  if (/교통|티머니|코레일|카카오t|택시|버스|지하철|주유/.test(t)) return findByName(['교통', '기타']);
  if (/쿠팡|네이버페이|무신사|올리브영|다이소|쇼핑/.test(t)) return findByName(['쇼핑', '생활용품', '기타']);
  if (/통신|skt|kt|lgu|월세|관리비|전기|가스|수도/.test(t)) return findByName(['주거·통신', '기타']);
  if (/병원|약국|의원|치과|의료/.test(t)) return findByName(['의료·건강', '기타']);
  return findByName(['기타']);
}

function readFileArrayBuffer(file: File): Promise<ArrayBuffer> {
  if (typeof file.arrayBuffer === 'function') {
    return file.arrayBuffer();
  }
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(reader.result as ArrayBuffer);
    reader.onerror = () => reject(reader.error ?? new Error('파일을 읽지 못했습니다.'));
    reader.readAsArrayBuffer(file);
  });
}

export async function parseKakaoBankXlsxLocally(
  file: File,
  password: string,
  targetAccountId: string,
  categories: Category[]
): Promise<Omit<ImportCandidateRow, 'selected' | 'isDuplicate'>[]> {
  const buf = await readFileArrayBuffer(file);
  const u8 = new Uint8Array(buf);
  let xlsxBuf = buf;
  if (u8[0] === 0xd0 && u8[1] === 0xcf && u8[2] === 0x11 && u8[3] === 0xe0) {
    if (!password) throw new Error('비밀번호가 설정된 파일입니다. 비밀번호를 입력해 주세요.');
    xlsxBuf = await decryptAgileXlsx(buf, password);
  }
  const zip = await unzipFiles(xlsxBuf);
  const parser = new DOMParser();
  const sharedStrings: string[] = [];
  const ssXml = await zip.readText('xl/sharedStrings.xml');
  if (ssXml) {
    const ssDoc = parser.parseFromString(ssXml, 'application/xml');
    const siList = ssDoc.getElementsByTagName('si');
    for (let i = 0; i < siList.length; i += 1) {
      const tNodes = siList[i].getElementsByTagName('t');
      let text = '';
      for (let j = 0; j < tNodes.length; j += 1) text += tNodes[j].textContent || '';
      sharedStrings.push(text);
    }
  }
  const sheetFile = zip.list().find((n) => /^xl\/worksheets\/sheet\d+\.xml$/i.test(n)) || 'xl/worksheets/sheet1.xml';
  const sheetXml = await zip.readText(sheetFile);
  if (!sheetXml) throw new Error('엑셀 시트 데이터를 찾을 수 없습니다.');

  const doc = parser.parseFromString(sheetXml, 'application/xml');
  const rowNodes = doc.getElementsByTagName('row');
  const rows: string[][] = [];
  for (let i = 0; i < rowNodes.length; i += 1) {
    const rowArr: string[] = [];
    const cells = rowNodes[i].getElementsByTagName('c');
    for (let j = 0; j < cells.length; j += 1) {
      const c = cells[j];
      const colIdx = colLettersToIndex(c.getAttribute('r'));
      const type = c.getAttribute('t');
      let val = '';
      if (type === 's') {
        const v = c.getElementsByTagName('v')[0];
        const si = v ? parseInt(v.textContent || '-1', 10) : -1;
        val = si >= 0 && si < sharedStrings.length ? sharedStrings[si] : '';
      } else if (type === 'inlineStr') {
        const tNodes = c.getElementsByTagName('t');
        for (let k = 0; k < tNodes.length; k += 1) val += tNodes[k].textContent || '';
      } else {
        const v = c.getElementsByTagName('v')[0];
        val = v ? v.textContent || '' : '';
      }
      if (colIdx >= 0) rowArr[colIdx] = val.trim();
      else rowArr.push(val.trim());
    }
    rows.push(rowArr);
  }

  let headerIdx = -1;
  const colMap: Record<string, number> = {};
  for (let i = 0; i < Math.min(rows.length, 30); i += 1) {
    const r = rows[i] || [];
    const dtCol = r.findIndex((cell) => String(cell || '').replace(/\s+/g, '') === '거래일시');
    if (dtCol !== -1) {
      headerIdx = i;
      r.forEach((cell, idx) => {
        const k = String(cell || '').replace(/\s+/g, '');
        if (k === '거래일시') colMap.dateTime = idx;
        else if (k === '구분') colMap.gubun = idx;
        else if (k === '거래금액') colMap.amount = idx;
        else if (k === '거래후잔액') colMap.balance = idx;
        else if (k === '거래구분') colMap.txKind = idx;
        else if (k === '내용') colMap.title = idx;
        else if (k === '메모') colMap.memo = idx;
      });
      break;
    }
  }
  if (headerIdx === -1) throw new Error('카카오뱅크 거래내역 헤더(거래일시)를 찾을 수 없습니다.');

  const result: Omit<ImportCandidateRow, 'selected' | 'isDuplicate'>[] = [];
  for (let i = headerIdx + 1; i < rows.length; i += 1) {
    const r = rows[i] || [];
    const rawDt = r[colMap.dateTime] || '';
    const m = /^(\d{4})[.\-/](\d{2})[.\-/](\d{2})/.exec(rawDt.trim());
    if (!m) continue;
    const txDate = `${m[1]}-${m[2]}-${m[3]}`;
    const rawGubun = r[colMap.gubun] || '';
    const rawAmount = r[colMap.amount] || '0';
    const rawBalance = r[colMap.balance] || '0';
    const txKind = r[colMap.txKind] || '';
    const title = (r[colMap.title] || '').trim() || txKind || '카카오뱅크 거래';
    const rawMemo = (r[colMap.memo] || '').trim();
    const txType: 'INCOME' | 'EXPENSE' = rawGubun.includes('입금') ? 'INCOME' : 'EXPENSE';
    const amount = Math.abs(Math.round(Number(rawAmount.replace(/,/g, '').trim()) || 0));
    if (amount <= 0) continue;
    const hashKey = `${rawDt.trim()}|${rawAmount.replace(/,/g, '').trim()}|${rawBalance.replace(/,/g, '').trim()}|${title}`;
    const importHash = await sha256Hex(hashKey);
    const memo = rawMemo ? (txKind ? `[${txKind}] ${rawMemo}` : rawMemo) : txKind ? `[${txKind}]` : '';
    result.push({
      tempId: `imp_${i}`,
      importHash,
      sourceType: 'EXCEL_IMPORT',
      dateTime: rawDt,
      txDate,
      txType,
      amount,
      title,
      memo,
      txKind,
      accountId: targetAccountId,
      categoryId: guessCategoryId(categories, txType, txKind, title),
    });
  }
  if (result.length === 0) throw new Error('가져올 수 있는 거래 내역이 없습니다.');
  return result;
}
