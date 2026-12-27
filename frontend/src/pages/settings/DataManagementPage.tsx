import React, { useState } from 'react';
import { Link } from 'react-router-dom';
import { Download, Upload } from 'lucide-react';
import { Button, Card, PageHeader } from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import { downloadTextFile, getTodayKST } from '../../utils/format';
import { SettingsLayout } from './SettingsNav';

export const DataManagementPage: React.FC = () => {
  const { bumpDataVersion, showToast } = useApp();
  const [importResult, setImportResult] = useState('');
  const [error, setError] = useState('');

  const handleExportCsv = async () => {
    const csv = await services.transactions.exportCsv();
    downloadTextFile(csv, `MY-MONEY-transactions-${getTodayKST()}.csv`, 'text/csv;charset=utf-8;');
    showToast('CSV 파일이 다운로드되었습니다.', 'success');
  };

  const handleExportJson = async () => {
    const json = await services.auth.exportUserJson();
    downloadTextFile(json, `MY-MONEY-backup-${getTodayKST()}.json`, 'application/json');
    showToast('JSON 백업 파일이 다운로드되었습니다.', 'success');
  };

  const handleSafeJsonImport = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file) return;
    setError('');
    setImportResult('');
    try {
      const text = await file.text();
      const res = await services.auth.importUserJsonSafely(text);
      bumpDataVersion();
      setImportResult(`추가 완료: ${res.insertedCount}건 / 중복·제외: ${res.skippedCount}건 (기존 데이터 보존)`);
      showToast('안전한 추가 가져오기가 완료되었습니다.', 'success');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'JSON 파일을 처리하지 못했습니다.');
    }
  };

  return (
    <div className="stack-md">
      <PageHeader title="데이터 관리" description="내보내기, 안전한 백업·추가 가져오기, 엑셀 가져오기" />
      <SettingsLayout>
        <div className="banner banner-info">
          공개 서비스에서는 기존 데이터를 덮어쓰는 복원을 금지하며, 기존 레거시 IndexedDB 데이터 이전은 지원하지 않습니다.
        </div>

        <Card className="stack-sm">
          <h2 className="card-title">거래내역 내보내기 및 엑셀 가져오기</h2>
          <div className="row-wrap">
            <Button variant="outline" onClick={handleExportCsv}>
              <Download size={15} aria-hidden="true" />
              CSV 내보내기 (UTF-8 BOM)
            </Button>
            <Link to="/transactions/import" className="btn btn-primary">
              <Upload size={15} aria-hidden="true" />
              카카오뱅크 엑셀 가져오기
            </Link>
          </div>
        </Card>

        <Card className="stack-sm">
          <h2 className="card-title">JSON 백업 및 안전한 추가 가져오기</h2>
          <p className="text-muted" style={{ margin: 0, fontSize: 13 }}>
            JSON 복원은 기존 데이터를 삭제하지 않고, 중복 해시를 확인해 신규 거래만 안전하게 추가합니다.
          </p>
          {importResult && <div className="banner banner-success">{importResult}</div>}
          {error && <div className="banner banner-danger" role="alert">{error}</div>}
          <div className="row-wrap">
            <Button variant="secondary" onClick={handleExportJson}>
              <Download size={15} aria-hidden="true" />
              내 데이터 JSON 내보내기
            </Button>
            <label className="btn btn-outline" style={{ cursor: 'pointer' }}>
              <Upload size={15} aria-hidden="true" />
              JSON 추가 가져오기
              <input type="file" accept="application/json,.json" hidden onChange={handleSafeJsonImport} />
            </label>
          </div>
        </Card>
      </SettingsLayout>
    </div>
  );
};
