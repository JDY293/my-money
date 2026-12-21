(function (global) {
  'use strict';

  // ---- Pure JS SHA-1 (fast synchronous spinCount loop for mobile) ----
  function sha1(bytes) {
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
      for (let j = 0; j < 16; j++) {
        w[j] = dv.getInt32(i + j * 4, false);
      }
      for (let j = 16; j < 80; j++) {
        const n = w[j - 3] ^ w[j - 8] ^ w[j - 14] ^ w[j - 16];
        w[j] = (n << 1) | (n >>> 31);
      }
      let a = h0, b = h1, c = h2, d = h3, e = h4;
      for (let j = 0; j < 80; j++) {
        let f, k;
        if (j < 20) {
          f = (b & c) | ((~b) & d);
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

  function concatBytes(a, b) {
    const out = new Uint8Array(a.length + b.length);
    out.set(a, 0);
    out.set(b, a.length);
    return out;
  }

  function u32le(val) {
    const out = new Uint8Array(4);
    new DataView(out.buffer).setUint32(0, val >>> 0, true);
    return out;
  }

  function utf16leBytes(str) {
    const out = new Uint8Array(str.length * 2);
    for (let i = 0; i < str.length; i++) {
      const code = str.charCodeAt(i);
      out[i * 2] = code & 0xff;
      out[i * 2 + 1] = (code >>> 8) & 0xff;
    }
    return out;
  }

  function base64ToBytes(b64) {
    const bin = atob(b64);
    const out = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
    return out;
  }

  function equalBytes(a, b, len) {
    const n = len !== undefined ? len : Math.min(a.length, b.length);
    if (a.length < n || b.length < n) return false;
    for (let i = 0; i < n; i++) {
      if (a[i] !== b[i]) return false;
    }
    return true;
  }

  // ---- OLE2 Compound File Reader ----
  function readOle2Streams(arrayBuffer) {
    const u8 = new Uint8Array(arrayBuffer);
    const dv = new DataView(arrayBuffer);
    const magic = [0xd0, 0xcf, 0x11, 0xe0, 0xa1, 0xb1, 0x1a, 0xe1];
    for (let i = 0; i < 8; i++) {
      if (u8[i] !== magic[i]) {
        throw new Error('OLE2 암호화 엑셀 파일 형식이 아닙니다.');
      }
    }

    const sectorSize = 1 << dv.getUint16(30, true);
    const miniSectorSize = 1 << dv.getUint16(32, true);
    const numFatSectors = dv.getUint32(44, true);
    const firstDirSector = dv.getUint32(48, true);
    const miniStreamCutoff = dv.getUint32(56, true);
    const firstMiniFatSector = dv.getUint32(60, true);
    const numMiniFatSectors = dv.getUint32(64, true);
    const firstDifatSector = dv.getUint32(68, true);

    const difat = [];
    for (let i = 0; i < 109 && difat.length < numFatSectors; i++) {
      const s = dv.getUint32(76 + i * 4, true);
      if (s < 0xfffffffc) difat.push(s);
    }
    let difatSec = firstDifatSector;
    while (difatSec < 0xfffffffc && difat.length < numFatSectors) {
      const off = (difatSec + 1) * sectorSize;
      const count = sectorSize / 4 - 1;
      for (let i = 0; i < count && difat.length < numFatSectors; i++) {
        const s = dv.getUint32(off + i * 4, true);
        if (s < 0xfffffffc) difat.push(s);
      }
      difatSec = dv.getUint32(off + count * 4, true);
    }

    const fat = [];
    for (const s of difat) {
      const off = (s + 1) * sectorSize;
      for (let i = 0; i < sectorSize / 4; i++) {
        fat.push(dv.getUint32(off + i * 4, true));
      }
    }

    function readChain(start) {
      const chunks = [];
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
    }

    const dirBytes = readChain(firstDirSector);
    const dirDv = new DataView(dirBytes.buffer, dirBytes.byteOffset, dirBytes.byteLength);
    const entries = [];
    for (let i = 0; i + 128 <= dirBytes.length; i += 128) {
      const nameLen = dirDv.getUint16(i + 64, true);
      if (nameLen === 0) continue;
      let name = '';
      for (let j = 0; j < nameLen - 2; j += 2) {
        name += String.fromCharCode(dirDv.getUint16(i + j, true));
      }
      const objType = dirBytes[i + 66];
      const startSec = dirDv.getUint32(i + 116, true);
      const sizeLow = dirDv.getUint32(i + 120, true);
      const sizeHigh = sectorSize === 512 ? 0 : dirDv.getUint32(i + 124, true);
      const size = sizeLow + sizeHigh * 0x100000000;
      entries.push({ name, objType, startSec, size });
    }

    const root = entries[0];
    const miniStream = root && root.startSec < 0xfffffffc
      ? readChain(root.startSec).subarray(0, root.size)
      : new Uint8Array(0);

    const miniFat = [];
    if (firstMiniFatSector < 0xfffffffc && numMiniFatSectors > 0) {
      const mfBytes = readChain(firstMiniFatSector);
      const mfDv = new DataView(mfBytes.buffer, mfBytes.byteOffset, mfBytes.byteLength);
      for (let i = 0; i + 4 <= mfBytes.length; i += 4) {
        miniFat.push(mfDv.getUint32(i, true));
      }
    }

    function readMiniChain(start, size) {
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
    }

    const streams = {};
    for (const e of entries) {
      if (e.objType === 2) {
        streams[e.name] = e.size < miniStreamCutoff
          ? readMiniChain(e.startSec, e.size)
          : readChain(e.startSec).subarray(0, e.size);
      }
    }
    return streams;
  }

  // ---- OOXML Agile Encryption Decryptor (AES-CBC + SHA-1) ----
  async function aesCbcDecryptRaw(keyBytes, ivBytes, dataBytes) {
    // Web Crypto AES-CBC expects PKCS7 padding, so append one encrypted dummy block
    // or encrypt a known padding block — simpler: use raw CBC block handling via subtle.decrypt
    // trick: AES-CBC decryption without padding check using a forged trailing block? Not needed:
    // we can append a block? No, we don't have key for encrypting. Wait: Office Agile Encryption
    // verifier inputs are 16 bytes (1 block) with zero padding, NOT PKCS7!
    // To avoid PKCS7 rejection in Web Crypto, we include a tiny 40-line AES-128-CBC decryptor
    // OR check length. Actually a compact pure-JS AES-CBC decryptor works in every browser
    // including non-HTTPS file:// testing and never fails on zero-padding!
    return aesDecryptCbcPure(keyBytes, ivBytes, dataBytes);
  }

  // Compact pure-JS AES-128/192/256 CBC decryptor (handles arbitrary zero-padded OOXML blocks)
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
    0x8c,0xa1,0x89,0x0d,0xbf,0xe6,0x42,0x68,0x41,0x99,0x2d,0x0f,0xb0,0x54,0xbb,0x16
  ]);
  const INV_SBOX = new Uint8Array(256);
  for (let i = 0; i < 256; i++) INV_SBOX[SBOX[i]] = i;
  const RCON = [0,1,2,4,8,16,32,64,128,27,54];

  function xtime(a) { return ((a << 1) ^ ((a & 0x80) ? 0x1b : 0)) & 0xff; }
  function gmul(a, b) {
    let p = 0;
    for (let i = 0; i < 8; i++) {
      if (b & 1) p ^= a;
      a = xtime(a);
      b >>>= 1;
    }
    return p;
  }

  function expandKey(key) {
    const Nk = key.length / 4;
    const Nr = Nk + 6;
    const w = new Uint8Array(16 * (Nr + 1));
    w.set(key);
    let i = Nk;
    const tmp = new Uint8Array(4);
    while (i < 4 * (Nr + 1)) {
      for (let j = 0; j < 4; j++) tmp[j] = w[(i - 1) * 4 + j];
      if (i % Nk === 0) {
        const t = tmp[0];
        tmp[0] = SBOX[tmp[1]] ^ RCON[i / Nk];
        tmp[1] = SBOX[tmp[2]];
        tmp[2] = SBOX[tmp[3]];
        tmp[3] = SBOX[t];
      } else if (Nk > 6 && i % Nk === 4) {
        for (let j = 0; j < 4; j++) tmp[j] = SBOX[tmp[j]];
      }
      for (let j = 0; j < 4; j++) w[i * 4 + j] = w[(i - Nk) * 4 + j] ^ tmp[j];
      i++;
    }
    return { w, Nr };
  }

  function invCipherBlock(block, w, Nr) {
    const s = new Uint8Array(block);
    const addRk = (r) => { for (let i = 0; i < 16; i++) s[i] ^= w[r * 16 + i]; };
    const invShiftSub = () => {
      const t = new Uint8Array(16);
      t[0]=INV_SBOX[s[0]]; t[1]=INV_SBOX[s[13]]; t[2]=INV_SBOX[s[10]]; t[3]=INV_SBOX[s[7]];
      t[4]=INV_SBOX[s[4]]; t[5]=INV_SBOX[s[1]];  t[6]=INV_SBOX[s[14]]; t[7]=INV_SBOX[s[11]];
      t[8]=INV_SBOX[s[8]]; t[9]=INV_SBOX[s[5]];  t[10]=INV_SBOX[s[2]]; t[11]=INV_SBOX[s[15]];
      t[12]=INV_SBOX[s[12]]; t[13]=INV_SBOX[s[9]]; t[14]=INV_SBOX[s[6]]; t[15]=INV_SBOX[s[3]];
      s.set(t);
    };
    const invMixCols = () => {
      for (let c = 0; c < 4; c++) {
        const i = c * 4;
        const a0 = s[i], a1 = s[i+1], a2 = s[i+2], a3 = s[i+3];
        s[i]   = gmul(a0,14)^gmul(a1,11)^gmul(a2,13)^gmul(a3,9);
        s[i+1] = gmul(a0,9)^gmul(a1,14)^gmul(a2,11)^gmul(a3,13);
        s[i+2] = gmul(a0,13)^gmul(a1,9)^gmul(a2,14)^gmul(a3,11);
        s[i+3] = gmul(a0,11)^gmul(a1,13)^gmul(a2,9)^gmul(a3,14);
      }
    };
    addRk(Nr);
    for (let r = Nr - 1; r >= 1; r--) {
      invShiftSub();
      addRk(r);
      invMixCols();
    }
    invShiftSub();
    addRk(0);
    return s;
  }

  function aesDecryptCbcPure(keyBytes, ivBytes, dataBytes) {
    const { w, Nr } = expandKey(keyBytes);
    const out = new Uint8Array(dataBytes.length);
    let prev = ivBytes;
    for (let off = 0; off < dataBytes.length; off += 16) {
      const cipherBlock = dataBytes.subarray(off, off + 16);
      const dec = invCipherBlock(cipherBlock, w, Nr);
      for (let i = 0; i < 16; i++) out[off + i] = dec[i] ^ prev[i];
      prev = cipherBlock;
    }
    return out;
  }

  async function decryptAgileXlsx(arrayBuffer, password) {
    const streams = readOle2Streams(arrayBuffer);
    const encInfo = streams['EncryptionInfo'];
    const pkg = streams['EncryptedPackage'];
    if (!encInfo || !pkg) {
      throw new Error('암호화 정보(EncryptionInfo)를 찾을 수 없습니다.');
    }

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
    if (!keyDataEl || !encKeyEl) {
      throw new Error('엑셀 암호화 메타데이터를 읽을 수 없습니다.');
    }

    const spinCount = parseInt(encKeyEl.getAttribute('spinCount'), 10);
    const salt = base64ToBytes(encKeyEl.getAttribute('saltValue'));
    const keyBits = parseInt(encKeyEl.getAttribute('keyBits'), 10);
    const hashAlg = (encKeyEl.getAttribute('hashAlgorithm') || 'SHA1').toUpperCase();
    if (hashAlg !== 'SHA1') {
      throw new Error(`지원하지 않는 해시 알고리즘입니다 (${hashAlg}).`);
    }

    const encVhi = base64ToBytes(encKeyEl.getAttribute('encryptedVerifierHashInput'));
    const encVhv = base64ToBytes(encKeyEl.getAttribute('encryptedVerifierHashValue'));
    const encKv = base64ToBytes(encKeyEl.getAttribute('encryptedKeyValue'));

    let h = sha1(concatBytes(salt, utf16leBytes(password)));
    for (let i = 0; i < spinCount; i++) {
      h = sha1(concatBytes(u32le(i), h));
    }

    const cb = keyBits / 8;
    function deriveKey(blockKey) {
      const d = sha1(concatBytes(h, new Uint8Array(blockKey)));
      const out = new Uint8Array(cb);
      out.fill(0x36);
      out.set(d.subarray(0, Math.min(d.length, cb)));
      return out;
    }

    const vhi = await aesCbcDecryptRaw(deriveKey([0xfe,0xa7,0xd2,0x76,0x3b,0x4b,0x9e,0x79]), salt, encVhi);
    const vhv = await aesCbcDecryptRaw(deriveKey([0xd7,0xaa,0x0f,0x6d,0x30,0x61,0x34,0x4e]), salt, encVhv);
    const calcHash = sha1(vhi);
    if (!equalBytes(vhv, calcHash, calcHash.length)) {
      throw new Error('비밀번호가 올바르지 않습니다.');
    }

    const secretKeyFull = await aesCbcDecryptRaw(deriveKey([0x14,0x6e,0x0b,0xe7,0xab,0xac,0xd0,0xd6]), salt, encKv);
    const secretKey = secretKeyFull.subarray(0, cb);

    const pkgDv = new DataView(pkg.buffer, pkg.byteOffset, pkg.byteLength);
    const totalSize = pkgDv.getUint32(0, true) + pkgDv.getUint32(4, true) * 0x100000000;
    const kdSalt = base64ToBytes(keyDataEl.getAttribute('saltValue'));
    const kdBlockSize = parseInt(keyDataEl.getAttribute('blockSize'), 10);

    const encData = pkg.subarray(8);
    const out = new Uint8Array(encData.length);
    const segSize = 4096;
    const segCount = Math.ceil(encData.length / segSize);
    for (let idx = 0; idx < segCount; idx++) {
      const start = idx * segSize;
      const end = Math.min(start + segSize, encData.length);
      const iv = sha1(concatBytes(kdSalt, u32le(idx))).subarray(0, kdBlockSize);
      const decSeg = await aesCbcDecryptRaw(secretKey, iv, encData.subarray(start, end));
      out.set(decSeg, start);
    }

    return out.subarray(0, totalSize).buffer;
  }

  // ---- Pure JS ZIP Reader (uses built-in DecompressionStream) ----
  async function unzipFiles(arrayBuffer) {
    const u8 = new Uint8Array(arrayBuffer);
    const dv = new DataView(arrayBuffer);

    let eocdOffset = -1;
    for (let i = u8.length - 22; i >= Math.max(0, u8.length - 65557); i--) {
      if (dv.getUint32(i, true) === 0x06054b50) {
        eocdOffset = i;
        break;
      }
    }
    if (eocdOffset === -1) {
      throw new Error('복호화된 XLSX(ZIP) 구조를 읽을 수 없습니다.');
    }

    const totalEntries = dv.getUint16(eocdOffset + 10, true);
    const cdOffset = dv.getUint32(eocdOffset + 16, true);
    const decoder = new TextDecoder('utf-8');
    const files = {};

    let pos = cdOffset;
    for (let i = 0; i < totalEntries; i++) {
      if (dv.getUint32(pos, true) !== 0x02014b50) break;
      const method = dv.getUint16(pos + 10, true);
      const compSize = dv.getUint32(pos + 20, true);
      const nameLen = dv.getUint16(pos + 28, true);
      const extraLen = dv.getUint16(pos + 30, true);
      const commentLen = dv.getUint16(pos + 32, true);
      const localOffset = dv.getUint32(pos + 42, true);
      const name = decoder.decode(u8.subarray(pos + 46, pos + 46 + nameLen));
      pos += 46 + nameLen + extraLen + commentLen;

      if (name.endsWith('/')) continue;
      if (dv.getUint32(localOffset, true) !== 0x04034b50) continue;
      const lNameLen = dv.getUint16(localOffset + 26, true);
      const lExtraLen = dv.getUint16(localOffset + 28, true);
      const dataStart = localOffset + 30 + lNameLen + lExtraLen;
      const compData = u8.subarray(dataStart, dataStart + compSize);

      files[name] = { method, compData };
    }

    return {
      async readText(name) {
        const entry = files[name];
        if (!entry) return null;
        if (entry.method === 0) {
          return decoder.decode(entry.compData);
        }
        if (entry.method === 8) {
          if (typeof DecompressionStream === 'undefined') {
            throw new Error('현재 브라우저가 DecompressionStream을 지원하지 않습니다.');
          }
          const ds = new DecompressionStream('deflate-raw');
          const writer = ds.writable.getWriter();
          writer.write(entry.compData);
          writer.close();
          const buf = await new Response(ds.readable).arrayBuffer();
          return decoder.decode(buf);
        }
        throw new Error(`지원하지 않는 압축 방식입니다 (${entry.method}).`);
      },
      list() {
        return Object.keys(files);
      }
    };
  }

  function colLettersToIndex(ref) {
    const m = /^([A-Z]+)/i.exec(ref || '');
    if (!m) return -1;
    let idx = 0;
    const s = m[1].toUpperCase();
    for (let i = 0; i < s.length; i++) {
      idx = idx * 26 + (s.charCodeAt(i) - 64);
    }
    return idx - 1;
  }

  async function parseXlsxRows(xlsxBuffer) {
    const zip = await unzipFiles(xlsxBuffer);
    const parser = new DOMParser();

    const sharedStrings = [];
    const ssXml = await zip.readText('xl/sharedStrings.xml');
    if (ssXml) {
      const ssDoc = parser.parseFromString(ssXml, 'application/xml');
      const siList = ssDoc.getElementsByTagName('si');
      for (let i = 0; i < siList.length; i++) {
        const tNodes = siList[i].getElementsByTagName('t');
        let text = '';
        for (let j = 0; j < tNodes.length; j++) text += tNodes[j].textContent || '';
        sharedStrings.push(text);
      }
    }

    const sheetFile = zip.list().find((n) => /^xl\/worksheets\/sheet\d+\.xml$/i.test(n)) || 'xl/worksheets/sheet1.xml';
    const sheetXml = await zip.readText(sheetFile);
    if (!sheetXml) throw new Error('엑셀 시트 데이터를 찾을 수 없습니다.');

    const doc = parser.parseFromString(sheetXml, 'application/xml');
    const rowNodes = doc.getElementsByTagName('row');
    const rows = [];

    for (let i = 0; i < rowNodes.length; i++) {
      const rNode = rowNodes[i];
      const rowArr = [];
      const cells = rNode.getElementsByTagName('c');
      for (let j = 0; j < cells.length; j++) {
        const c = cells[j];
        const colIdx = colLettersToIndex(c.getAttribute('r'));
        const type = c.getAttribute('t');
        let val = '';
        if (type === 's') {
          const v = c.getElementsByTagName('v')[0];
          const si = v ? parseInt(v.textContent, 10) : -1;
          val = si >= 0 && si < sharedStrings.length ? sharedStrings[si] : '';
        } else if (type === 'inlineStr') {
          const tNodes = c.getElementsByTagName('t');
          for (let k = 0; k < tNodes.length; k++) val += tNodes[k].textContent || '';
        } else {
          const v = c.getElementsByTagName('v')[0];
          val = v ? (v.textContent || '') : '';
        }
        if (colIdx >= 0) rowArr[colIdx] = val.trim();
        else rowArr.push(val.trim());
      }
      rows.push(rowArr);
    }
    return rows;
  }

  // ---- KakaoBank Parser & Hash ----
  function normalizeAmount(val) {
    const num = Math.abs(Math.round(Number(String(val || '').replace(/,/g, '').trim()) || 0));
    return num;
  }

  function normalizeDate(dtStr) {
    const m = /^(\d{4})[.\-\/](\d{2})[.\-\/](\d{2})/.exec(String(dtStr || '').trim());
    if (!m) return '';
    return `${m[1]}-${m[2]}-${m[3]}`;
  }

  function makeImportHash(dtStr, rawAmount, rawBalance, title) {
    const key = `${String(dtStr).trim()}|${String(rawAmount).replace(/,/g, '').trim()}|${String(rawBalance).replace(/,/g, '').trim()}|${String(title).trim()}`;
    let h = 5381;
    for (let i = 0; i < key.length; i++) {
      h = ((h << 5) + h + key.charCodeAt(i)) >>> 0;
    }
    return `kb_${h.toString(36)}_${key.length}`;
  }

  function guessCategoryId(app, type, txKind, title) {
    const cats = app.data.categories.filter((c) => c.type === type);
    const findByName = (names) => {
      for (const name of names) {
        const found = cats.find((c) => c.name === name);
        if (found) return found.id;
      }
      return '';
    };

    const t = `${txKind} ${title}`.toLowerCase();
    if (type === 'income') {
      if (t.includes('이자') || t.includes('캐시백')) return findByName(['금융수익', '부수입', '기타']);
      if (t.includes('급여') || t.includes('월급')) return findByName(['월급', '기타']);
      return findByName(['기타', '용돈', '부수입']) || (cats[0] ? cats[0].id : '');
    }

    if (/스타벅스|투썸|이디야|메가|컴포즈|빽다방|카페|커피|베이커리|디저트/.test(t)) {
      return findByName(['카페·간식', '식비', '기타']);
    }
    if (/배달|우아한형제|쿠팡이츠|요기요|떡볶이|식당|김밥|버거|맥도날드|롯데리아|gs25|cu|씨유|세븐일레븐|이마트24|프레시|마트|편의점|풍경/.test(t)) {
      return findByName(['식비', '기타']);
    }
    if (/교통|티머니|코레일|카카오t|택시|버스|지하철|주유/.test(t)) {
      return findByName(['교통', '기타']);
    }
    if (/쿠팡|네이버페이|무신사|올리브영|다이소|쇼핑/.test(t)) {
      return findByName(['쇼핑', '생활용품', '기타']);
    }
    if (/통신|skt|kt|lgu|월세|관리비|전기|가스|수도/.test(t)) {
      return findByName(['주거·통신', '기타']);
    }
    if (/병원|약국|의원|치과|의료/.test(t)) {
      return findByName(['의료·건강', '기타']);
    }
    return findByName(['기타']) || (cats[0] ? cats[0].id : '');
  }

  function extractKakaoBankTransactions(app, rows, targetAccountId) {
    let headerIdx = -1;
    let colMap = {};

    for (let i = 0; i < Math.min(rows.length, 30); i++) {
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

    if (headerIdx === -1) {
      throw new Error('카카오뱅크 거래내역 헤더(거래일시)를 찾을 수 없습니다.');
    }

    const existingHashes = new Set(
      app.data.transactions
        .map((t) => t.importHash)
        .filter(Boolean)
    );

    const parsed = [];
    for (let i = headerIdx + 1; i < rows.length; i++) {
      const r = rows[i] || [];
      const rawDt = r[colMap.dateTime] || '';
      const date = normalizeDate(rawDt);
      if (!date) continue;

      const rawGubun = r[colMap.gubun] || '';
      const rawAmount = r[colMap.amount] || '0';
      const rawBalance = r[colMap.balance] || '0';
      const txKind = r[colMap.txKind] || '';
      const title = (r[colMap.title] || '').trim() || txKind || '카카오뱅크 거래';
      const rawMemo = (r[colMap.memo] || '').trim();

      const type = rawGubun.includes('입금') ? 'income' : 'expense';
      const amount = normalizeAmount(rawAmount);
      if (amount <= 0) continue;

      const importHash = makeImportHash(rawDt, rawAmount, rawBalance, title);
      const isDuplicate = existingHashes.has(importHash);
      const memo = rawMemo ? (txKind ? `[${txKind}] ${rawMemo}` : rawMemo) : (txKind ? `[${txKind}]` : '');

      parsed.push({
        selected: !isDuplicate,
        isDuplicate,
        importHash,
        importSource: 'kakaobank',
        dateTime: rawDt,
        date,
        type,
        amount,
        title,
        memo,
        txKind,
        accountId: targetAccountId,
        categoryId: guessCategoryId(app, type, txKind, title)
      });
    }

    if (parsed.length === 0) {
      throw new Error('가져올 수 있는 거래 내역이 없습니다.');
    }
    return parsed;
  }

  // ---- UI Controller ----
  let pendingItems = [];

  function openImportModal(app) {
    app.closeModal('settings-modal');
    pendingItems = [];

    const accounts = app.data.accounts.filter((a) => a.isActive !== false);
    const accOptions = (accounts.length > 0 ? accounts : app.data.accounts)
      .map((a) => `<option value="${a.id}">${app.escapeHtml(a.name)}</option>`)
      .join('');

    app.openModal('카카오뱅크 엑셀 가져오기', `
      <div class="kb-import-step1" id="kb-step-1">
        <p class="kb-desc">카카오뱅크 거래내역 <strong>.xlsx</strong> 파일을 브라우저에서 직접 복호화합니다. 비밀번호와 금융 데이터는 외부로 전송·저장되지 않습니다.</p>
        <div class="form-group">
          <label for="kb-file-input">엑셀 파일 (.xlsx)</label>
          <input type="file" id="kb-file-input" class="input-field" accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet,application/octet-stream">
        </div>
        <div class="form-group">
          <label for="kb-password-input">파일 비밀번호 (비밀번호가 없는 파일은 비워두기)</label>
          <input type="password" id="kb-password-input" class="input-field" placeholder="예: 생년월일 6자리" autocomplete="off">
        </div>
        <div class="form-group">
          <label for="kb-account-select">등록할 계좌</label>
          <select id="kb-account-select" class="input-field">${accOptions}</select>
        </div>
        <button type="button" id="kb-btn-parse" class="btn-primary full-width">파일 열기 및 미리보기</button>
        <div id="kb-error-msg" class="kb-error hidden"></div>
      </div>
      <div id="kb-step-2" class="hidden"></div>
    `);

    const btnParse = document.getElementById('kb-btn-parse');
    btnParse.addEventListener('click', async () => {
      const fileInput = document.getElementById('kb-file-input');
      const pwInput = document.getElementById('kb-password-input');
      const accSelect = document.getElementById('kb-account-select');
      const errEl = document.getElementById('kb-error-msg');
      errEl.classList.add('hidden');

      const file = fileInput.files && fileInput.files[0];
      if (!file) {
        errEl.textContent = '엑셀(.xlsx) 파일을 선택해 주세요.';
        errEl.classList.remove('hidden');
        return;
      }

      let password = pwInput.value || '';
      pwInput.value = '';
      btnParse.disabled = true;
      btnParse.textContent = '복호화 및 분석 중...';

      try {
        const buf = await file.arrayBuffer();
        const u8 = new Uint8Array(buf);
        let xlsxBuf = buf;

        if (u8[0] === 0xd0 && u8[1] === 0xcf && u8[2] === 0x11 && u8[3] === 0xe0) {
          if (!password) {
            throw new Error('비밀번호가 설정된 파일입니다. 비밀번호를 입력해 주세요.');
          }
          xlsxBuf = await decryptAgileXlsx(buf, password);
        }
        password = '';

        const rows = await parseXlsxRows(xlsxBuf);
        pendingItems = extractKakaoBankTransactions(app, rows, accSelect.value);
        renderPreviewStep(app);
      } catch (err) {
        password = '';
        errEl.textContent = err && err.message ? err.message : '파일을 처리하는 중 오류가 발생했습니다.';
        errEl.classList.remove('hidden');
        btnParse.disabled = false;
        btnParse.textContent = '파일 열기 및 미리보기';
      }
    });
  }

  function renderPreviewStep(app) {
    const step1 = document.getElementById('kb-step-1');
    const step2 = document.getElementById('kb-step-2');
    step1.classList.add('hidden');
    step2.classList.remove('hidden');

    const total = pendingItems.length;
    const dupCount = pendingItems.filter((i) => i.isDuplicate).length;
    const newCount = total - dupCount;
    const selectedCount = pendingItems.filter((i) => i.selected).length;

    const catOptionsHtml = (type, selectedId) => app.data.categories
      .filter((c) => c.type === type)
      .map((c) => `<option value="${c.id}" ${c.id === selectedId ? 'selected' : ''}>${app.escapeHtml(c.name)}</option>`)
      .join('');

    const rowsHtml = pendingItems.map((item, idx) => `
      <div class="kb-row ${item.isDuplicate ? 'kb-dup' : ''}">
        <label class="kb-row-top">
          <input type="checkbox" class="kb-chk" data-idx="${idx}" ${item.selected ? 'checked' : ''}>
          <div class="kb-row-info">
            <div class="kb-row-title">
              ${app.escapeHtml(item.title)}
              ${item.isDuplicate ? '<span class="kb-badge-dup">중복</span>' : ''}
            </div>
            <div class="tx-sub">${item.date} · ${app.escapeHtml(item.txKind || (item.type === 'income' ? '입금' : '출금'))}</div>
          </div>
          <div class="kb-row-amt ${item.type === 'income' ? 'text-income' : 'text-expense'}">
            ${item.type === 'income' ? '+' : '-'}${app.formatKRW(item.amount)}
          </div>
        </label>
        <div class="kb-row-controls">
          <select class="input-field input-sm kb-cat-sel" data-idx="${idx}">
            ${catOptionsHtml(item.type, item.categoryId)}
          </select>
        </div>
      </div>
    `).join('');

    step2.innerHTML = `
      <div class="kb-summary">
        <span>전체 <strong>${total}</strong>건</span>
        <span>신규 <strong>${newCount}</strong>건</span>
        <span>중복 <strong>${dupCount}</strong>건</span>
      </div>
      <div class="kb-bulk-actions">
        <button type="button" class="btn-secondary btn-sm" id="kb-select-new">신규만 선택</button>
        <button type="button" class="btn-secondary btn-sm" id="kb-select-none">전체 해제</button>
      </div>
      <div class="kb-preview-list">${rowsHtml}</div>
      <button type="button" id="kb-btn-save" class="btn-primary full-width" style="margin-top:12px;">
        선택한 ${selectedCount}건 가계부에 등록
      </button>
    `;

    const updateSaveLabel = () => {
      const cnt = pendingItems.filter((i) => i.selected).length;
      const btn = document.getElementById('kb-btn-save');
      btn.textContent = `선택한 ${cnt}건 가계부에 등록`;
      btn.disabled = cnt === 0;
    };

    step2.querySelectorAll('.kb-chk').forEach((chk) => {
      chk.addEventListener('change', (e) => {
        pendingItems[Number(e.target.dataset.idx)].selected = e.target.checked;
        updateSaveLabel();
      });
    });

    step2.querySelectorAll('.kb-cat-sel').forEach((sel) => {
      sel.addEventListener('change', (e) => {
        pendingItems[Number(e.target.dataset.idx)].categoryId = e.target.value;
      });
    });

    document.getElementById('kb-select-new').addEventListener('click', () => {
      pendingItems.forEach((item, idx) => {
        item.selected = !item.isDuplicate;
        const chk = step2.querySelector(`.kb-chk[data-idx="${idx}"]`);
        if (chk) chk.checked = item.selected;
      });
      updateSaveLabel();
    });

    document.getElementById('kb-select-none').addEventListener('click', () => {
      pendingItems.forEach((item, idx) => {
        item.selected = false;
        const chk = step2.querySelector(`.kb-chk[data-idx="${idx}"]`);
        if (chk) chk.checked = false;
      });
      updateSaveLabel();
    });

    document.getElementById('kb-btn-save').addEventListener('click', async () => {
      const toSave = pendingItems.filter((i) => i.selected);
      if (toSave.length === 0) return;

      const btn = document.getElementById('kb-btn-save');
      btn.disabled = true;
      btn.textContent = '저장 중...';

      const nowIso = new Date().toISOString();
      for (const item of toSave) {
        await MMDB.put('transactions', {
          id: MMDB.makeId('tx'),
          type: item.type,
          amount: item.amount,
          date: item.date,
          categoryId: item.categoryId,
          accountId: item.accountId,
          fromAccountId: '',
          toAccountId: '',
          title: item.title,
          memo: item.memo,
          recurringId: '',
          importSource: item.importSource,
          importHash: item.importHash,
          createdAt: nowIso,
          updatedAt: nowIso
        });
      }

      pendingItems = [];
      await app.reloadAll();
      app.closeModal('dynamic-modal');
      app.showToast(`카카오뱅크 거래 ${toSave.length}건이 등록되었습니다.`);
    });

    updateSaveLabel();
  }

  document.addEventListener('DOMContentLoaded', () => {
    const triggerBtn = document.getElementById('btn-open-kakaobank-import');
    if (triggerBtn) {
      triggerBtn.addEventListener('click', () => openImportModal(global.MM));
    }
  });

  global.MMKakaoImport = {
    openImportModal,
    decryptAgileXlsx,
    parseXlsxRows,
    extractKakaoBankTransactions
  };
})(window);
