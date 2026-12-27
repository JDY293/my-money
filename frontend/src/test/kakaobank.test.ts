import { describe, expect, it, vi } from 'vitest';
import { parseKakaoBankXlsxLocally } from '../utils/kakaobank';
import type { Category } from '../types/domain';

const TEST_CATEGORIES: Category[] = [
  { id: 'cat_in_1', name: '월급', txType: 'INCOME', color: '#0F8A5F', isDefault: true, transactionCount: 0 },
  { id: 'cat_in_4', name: '금융수익', txType: 'INCOME', color: '#0D9488', isDefault: true, transactionCount: 0 },
  { id: 'cat_ex_1', name: '식비', txType: 'EXPENSE', color: '#D9383A', isDefault: true, transactionCount: 0 },
  { id: 'cat_ex_2', name: '카페·간식', txType: 'EXPENSE', color: '#E09F3E', isDefault: true, transactionCount: 0 },
  { id: 'cat_ex_10', name: '기타', txType: 'EXPENSE', color: '#6F7C75', isDefault: true, transactionCount: 0 },
];

/** Builds an uncompressed (STORE, method=0) ZIP file in memory for testing XLSX parsing without network. */
function buildStoredZip(files: Record<string, string>): Uint8Array {
  const encoder = new TextEncoder();
  const localParts: Uint8Array[] = [];
  const cdParts: Uint8Array[] = [];
  let offset = 0;

  for (const [name, content] of Object.entries(files)) {
    const nameBytes = encoder.encode(name);
    const dataBytes = encoder.encode(content);

    const local = new Uint8Array(30 + nameBytes.length + dataBytes.length);
    const ldv = new DataView(local.buffer);
    ldv.setUint32(0, 0x04034b50, true);
    ldv.setUint16(4, 20, true);
    ldv.setUint16(8, 0, true); // method = STORE
    ldv.setUint32(18, dataBytes.length, true);
    ldv.setUint32(22, dataBytes.length, true);
    ldv.setUint16(26, nameBytes.length, true);
    local.set(nameBytes, 30);
    local.set(dataBytes, 30 + nameBytes.length);
    localParts.push(local);

    const cd = new Uint8Array(46 + nameBytes.length);
    const cdv = new DataView(cd.buffer);
    cdv.setUint32(0, 0x02014b50, true);
    cdv.setUint16(10, 0, true);
    cdv.setUint32(20, dataBytes.length, true);
    cdv.setUint32(24, dataBytes.length, true);
    cdv.setUint16(28, nameBytes.length, true);
    cdv.setUint32(42, offset, true);
    cd.set(nameBytes, 46);
    cdParts.push(cd);

    offset += local.length;
  }

  const cdSize = cdParts.reduce((s, p) => s + p.length, 0);
  const eocd = new Uint8Array(22);
  const edv = new DataView(eocd.buffer);
  edv.setUint32(0, 0x06054b50, true);
  edv.setUint16(10, cdParts.length, true);
  edv.setUint32(12, cdSize, true);
  edv.setUint32(16, offset, true);

  const total = offset + cdSize + eocd.length;
  const out = new Uint8Array(total);
  let pos = 0;
  for (const p of localParts) { out.set(p, pos); pos += p.length; }
  for (const p of cdParts) { out.set(p, pos); pos += p.length; }
  out.set(eocd, pos);
  return out;
}

function makeSampleXlsxFile(name = 'kakaobank.xlsx'): File {
  const sheetXml = `<?xml version="1.0" encoding="UTF-8"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetData>
    <row r="1">
      <c r="A1" t="inlineStr"><is><t>거래일시</t></is></c>
      <c r="B1" t="inlineStr"><is><t>구분</t></is></c>
      <c r="C1" t="inlineStr"><is><t>거래금액</t></is></c>
      <c r="D1" t="inlineStr"><is><t>거래후잔액</t></is></c>
      <c r="E1" t="inlineStr"><is><t>거래구분</t></is></c>
      <c r="F1" t="inlineStr"><is><t>내용</t></is></c>
      <c r="G1" t="inlineStr"><is><t>메모</t></is></c>
    </row>
    <row r="2">
      <c r="A2" t="inlineStr"><is><t>2026.12.10 12:30:00</t></is></c>
      <c r="B2" t="inlineStr"><is><t>출금</t></is></c>
      <c r="C2" t="inlineStr"><is><t>-5,500</t></is></c>
      <c r="D2" t="inlineStr"><is><t>1,000,000</t></is></c>
      <c r="E2" t="inlineStr"><is><t>체크카드결제</t></is></c>
      <c r="F2" t="inlineStr"><is><t>스타벅스 강남점</t></is></c>
      <c r="G2" t="inlineStr"><is><t>아이스 라떼</t></is></c>
    </row>
    <row r="3">
      <c r="A3" t="inlineStr"><is><t>2026.12.11 09:00:00</t></is></c>
      <c r="B3" t="inlineStr"><is><t>입금</t></is></c>
      <c r="C3" t="inlineStr"><is><t>1,200</t></is></c>
      <c r="D3" t="inlineStr"><is><t>1,001,200</t></is></c>
      <c r="E3" t="inlineStr"><is><t>입출금통장 이자</t></is></c>
      <c r="F3" t="inlineStr"><is><t>이자입금</t></is></c>
      <c r="G3" t="inlineStr"><is><t></t></is></c>
    </row>
  </sheetData>
</worksheet>`;
  const zipBytes = buildStoredZip({ 'xl/worksheets/sheet1.xml': sheetXml });
  return new File([zipBytes as BlobPart], name, {
    type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  });
}

describe('KakaoBank XLSX Local Parser', () => {
  it('parses valid XLSX rows locally with zero network calls and produces consistent SHA-256 hashes', async () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch');
    const file = makeSampleXlsxFile();

    const first = await parseKakaoBankXlsxLocally(file, '', 'acc_bank', TEST_CATEGORIES);
    const second = await parseKakaoBankXlsxLocally(file, '', 'acc_bank', TEST_CATEGORIES);

    expect(fetchSpy).not.toHaveBeenCalled();
    expect(first).toHaveLength(2);
    expect(first[0].txType).toBe('EXPENSE');
    expect(first[0].amount).toBe(5500);
    expect(first[0].categoryId).toBe('cat_ex_2'); // 카페·간식 auto-matched
    expect(first[1].txType).toBe('INCOME');
    expect(first[1].categoryId).toBe('cat_in_4'); // 금융수익 auto-matched
    expect(first[0].importHash).toBe(second[0].importHash);
    expect(first[0].importHash).not.toBe(first[1].importHash);
    fetchSpy.mockRestore();
  });

  it('rejects corrupted non-ZIP files clearly', async () => {
    const bad = new File([new Uint8Array([1, 2, 3, 4, 5, 6, 7, 8])], 'broken.xlsx');
    await expect(parseKakaoBankXlsxLocally(bad, '', 'acc_bank', TEST_CATEGORIES)).rejects.toThrow(
      '복호화된 XLSX(ZIP) 구조를 읽을 수 없습니다.'
    );
  });

  it('requires password for OLE2 encrypted files without sending anything over network', async () => {
    const ole2Magic = new Uint8Array([0xd0, 0xcf, 0x11, 0xe0, 0xa1, 0xb1, 0x1a, 0xe1, 0, 0, 0, 0]);
    const encFile = new File([ole2Magic], 'encrypted.xlsx');
    await expect(parseKakaoBankXlsxLocally(encFile, '', 'acc_bank', TEST_CATEGORIES)).rejects.toThrow(
      '비밀번호가 설정된 파일입니다.'
    );
  });
});
