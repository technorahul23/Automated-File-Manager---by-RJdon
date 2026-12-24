import { useState } from 'react';
import { change, useLoad, type DataFolder } from './api';
import { reasonText, t } from './strings';

/**
 * Settings, "Where your data is kept": the owner may keep the app's data in a folder of their
 * choice. The folder is picked on the PC with the folder window; the move happens at the next start.
 */
export function DataFolderCard() {
  const state = useLoad<DataFolder>('/api/data-folder');
  const [message, setMessage] = useState('');
  const [working, setWorking] = useState(false);
  const d = state.data;
  if (!d) return null;

  const run = async (path: string) => {
    setWorking(true);
    setMessage('');
    const r = await change(path);
    if (!r.ok) setMessage(reasonText(r.reason));
    await state.reload();
    setWorking(false);
  };

  const waiting = d.pending !== '' || d.pendingStandard;
  return (
    <div className="card">
      <h2>{t('dataFolderTitle')}</h2>
      <p className="hint">{t('dataFolderIntro')}</p>
      <p>
        <strong>{d.isStandard ? t('dataFolderStandard') : d.folder}</strong>
        {d.isStandard && <span className="hint"> ({d.folder})</span>}
      </p>

      {d.last === 'MOVED' && <p role="status">{t('dataFolderMoved')}</p>}
      {d.last === 'MOVED_OLD_KEPT' && <p className="warn">{t('dataFolderMovedOldKept', { folder: d.oldFolder })}</p>}
      {d.last === 'FAILED' && <p className="bad">{t('dataFolderFailed')}</p>}
      {d.last !== '' && (
        <div className="actions">
          <button type="button" disabled={working} onClick={() => void run('/api/data-folder/seen')}>
            {t('dataFolderOk')}
          </button>
        </div>
      )}

      {waiting ? (
        <>
          <p className="warn" role="status">
            {d.pendingStandard ? t('dataFolderPendingStandard') : t('dataFolderPending', { folder: d.pending })}
          </p>
          <p className="hint">{t('dataFolderRestart')}</p>
          <div className="actions">
            <button type="button" disabled={working} onClick={() => void run('/api/data-folder/cancel')}>
              {t('dataFolderCancel')}
            </button>
          </div>
        </>
      ) : (
        <div className="actions">
          <button type="button" disabled={working || !d.canPick} onClick={() => void run('/api/data-folder/pick')}>
            {t('dataFolderPick')}
          </button>
          {!d.isStandard && (
            <button type="button" disabled={working} onClick={() => void run('/api/data-folder/standard')}>
              {t('dataFolderUseStandard')}
            </button>
          )}
          {working && <span className="hint">{t('selectFolderWaiting')}</span>}
          {!d.canPick && <span className="hint">{t('selectFolderUnavailable')}</span>}
        </div>
      )}
      <p className="hint">{t('dataFolderHow')}</p>
      {message && (
        <p className="bad" role="alert">
          {message}
        </p>
      )}
    </div>
  );
}
