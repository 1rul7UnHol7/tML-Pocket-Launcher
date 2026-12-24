import { useEffect, useState } from 'react';
import { Button, Icon, IconButton, Switch } from '../../components/ui';
import { useTranslation } from '../../i18n';
import { nativeRequest } from '../../native/bridge';
import { useLauncher } from '../../state/launcher';
import { usePreviewLayer } from './use-preview-layer';
import { LayoutThumbnail } from './layout-thumbnail';
import { PackFiles, type PackFile } from './control-pack-files';
import { PackArrows, usePackRows } from './control-pack-paging';
import './control-pack-library.css';

type PackDetails = { name: string; author: string; layoutVersion: string; description: string };
type Pack = Partial<PackDetails> & {
  id: string;
  name: string;
  createdAt: number;
  sizeBytes: number;
  skippedControls?: number;
  bundled?: boolean;
};
type PackList = { packs: Pack[]; activeId?: string; selectedId?: string };
type Action = 'save' | 'import' | 'apply' | 'delete' | 'export' | 'copy';

function NewPackForm({
  disabled,
  onSave,
  onCancel,
}: {
  disabled: boolean;
  onSave: (details: PackDetails) => void;
  onCancel: () => void;
}) {
  const { t } = useTranslation();
  const [name, setName] = useState('');
  return (
    <form
      className="pack-create"
      onSubmit={(event) => {
        event.preventDefault();
        if (!name.trim()) return;
        const data = new FormData(event.currentTarget);
        const value = (field: string) => String(data.get(field) ?? '').trim();
        onSave({
          name: name.trim(),
          author: value('author'),
          layoutVersion: value('layoutVersion'),
          description: value('description'),
        });
      }}
    >
      <h2>{t('保存当前布局为包')}</h2>
      <fieldset disabled={disabled}>
        <label className="pack-full">
          {t('布局包名称')}
          <input
            required
            maxLength={80}
            value={name}
            onChange={(event) => setName(event.target.value)}
          />
        </label>
        <label>
          {t('作者')}
          <input name="author" maxLength={128} />
        </label>
        <label>
          {t('版本')}
          <input name="layoutVersion" maxLength={64} defaultValue="1.0" />
        </label>
        <label className="pack-full">
          {t('布局说明')}
          <textarea name="description" rows={2} maxLength={4096} />
        </label>
      </fieldset>
      <div className="pack-actions">
        <Button type="submit" variant="primary" disabled={disabled || !name.trim()}>
          {t('保存')}
        </Button>
        <Button disabled={disabled} onClick={onCancel}>
          {t('取消')}
        </Button>
      </div>
    </form>
  );
}

export function ControlPackLibrary() {
  const { nativeState } = useLauncher();
  return <Library key={nativeState?.activeInstance ?? 'default'} />;
}

function Library() {
  const { t, locale } = useTranslation();
  const { nativeState, notify } = useLauncher();
  const [list, setList] = useState<PackList>({ packs: [] });
  const [showGameBackground, changeGameBackground] = usePreviewLayer('background');
  const [selectedId, setSelectedId] = useState('');
  const [generation, setGeneration] = useState(0);
  const [loading, setLoading] = useState(true);
  const [running, setRunning] = useState(false);
  const [error, setError] = useState('');
  const [mode, setMode] = useState<'browse' | 'create' | 'import' | 'export' | 'info'>('browse');
  const { ref, rows } = usePackRows();
  const [confirm, setConfirm] = useState<{ action: 'apply' | 'delete'; id: string }>();
  const busy = loading || running || nativeState?.busy;
  const { packs, activeId } = list;
  const index = Math.max(
    0,
    packs.findIndex((pack) => pack.id === selectedId),
  );
  const selected = packs[index];
  const hasPeArt = nativeState?.installedTerraria?.some((edition) => edition.hasPeTextures);
  const savedSource = nativeState?.preferences.controlTextureSource;
  const textureSource = savedSource === 'calamity' || (hasPeArt && savedSource === 'pe') ? savedSource : 'drawn';

  async function selectTextureSource(source: string) {
    setRunning(true);
    try {
      await nativeRequest('settings.save', { preferences: { controlTextureSource: source } });
    } catch (failure) {
      notify(t(failure instanceof Error ? failure.message : 'Android 操作失败'));
    } finally {
      setRunning(false);
    }
  }

  function receive(result: PackList, preferred?: string) {
    setList(result);
    setSelectedId((current) => {
      const ids = [preferred, current, result.activeId];
      return (
        ids.find((id) => result.packs.some((pack) => pack.id === id)) ?? result.packs[0]?.id ?? ''
      );
    });
  }

  useEffect(() => {
    let mounted = true;
    setLoading(true);
    setError('');
    nativeRequest<PackList>('controls.packs.list')
      .then((result) => {
        if (mounted) receive(result);
      })
      .catch((failure: Error) => {
        if (mounted) setError(failure.message);
      })
      .finally(() => {
        if (mounted) setLoading(false);
      });
    return () => {
      mounted = false;
    };
  }, [generation]);

  useEffect(() => {
    const refresh = () => setGeneration((value) => value + 1);
    window.addEventListener('launcher:game-returned', refresh);
    return () => window.removeEventListener('launcher:game-returned', refresh);
  }, []);

  useEffect(() => {
    if (mode === 'browse' && !confirm) return;
    const back = (event: Event) => {
      event.stopImmediatePropagation();
      if (!running) {
        setConfirm(undefined);
        setMode('browse');
      }
    };
    window.addEventListener('launcher:back', back, true);
    return () => window.removeEventListener('launcher:back', back, true);
  }, [mode, confirm, running]);

  async function run(action: Action, details?: PackDetails | PackFile) {
    if (busy) return;
    setRunning(true);
    setError('');
    setConfirm(undefined);
    try {
      const method = 'controls.packs.' + action;
      if (action === 'save' || action === 'import' || action === 'delete') {
        const params = action === 'delete' ? { id: selected.id } : details;
        const result = await nativeRequest<PackList>(method, params);
        const newPack = result.packs.find(
          (pack) => !packs.some((existing) => existing.id === pack.id),
        );
        receive(result, result.selectedId || newPack?.id);
        setMode('browse');
      } else if (action === 'apply') {
        await nativeRequest(method, { id: selected.id });
        notify(t('布局已应用，下次启动游戏时生效。'));
        setGeneration((value) => value + 1);
      } else {
        const result = await nativeRequest<{ completed: boolean }>(method, {
          id: selected.id,
          name: selected.name,
          ...details,
        });
        if (result.completed) {
          notify(t(action === 'export' ? '布局包已导出' : '布局包文件已复制'));
          setMode('browse');
        }
      }
    } catch (failure) {
      notify(t(failure instanceof Error ? failure.message : 'Android 操作失败'));
    } finally {
      setRunning(false);
    }
  }

  const start = Math.floor(index / rows) * rows;
  function select(next: number) {
    if (!packs[next] || busy) return;
    setConfirm(undefined);
    setMode('browse');
    setSelectedId(packs[next].id);
  }
  const author = selected?.author || t('未署名');
  const displayName = (pack: Pack) => pack.bundled ? t(pack.name) : pack.name;
  const version = selected?.layoutVersion || t('未注明');
  const description = selected?.description
    ? (selected.bundled ? t(selected.description) : selected.description)
    : t('暂无布局说明。');
  const warning = selected?.skippedControls
    ? t('此布局包中有 {count} 个控件暂不支持，导入时已跳过。', { count: selected.skippedControls })
    : '';
  const info = selected
    ? [
        displayName(selected),
        t('作者') + ' · ' + author,
        t('版本') + ' · ' + version,
        description,
        warning,
        new Date(selected.createdAt).toLocaleDateString(locale) +
          ' · ' +
          Math.max(1, Math.ceil(selected.sizeBytes / 1024)) +
          ' KiB',
      ]
        .filter(Boolean)
        .join('\n\n')
    : '';

  return (
    <section className="control-pack-library" aria-labelledby="screen-title">
      <aside className="pack-selector">
        <h2 className="pack-index-title">
          <Icon name="layout" />
          {t('控制布局包')}
        </h2>
        <select
          className="pack-picker"
          aria-label={t('选择布局包')}
          value={selected?.id ?? ''}
          disabled={busy || !packs.length}
          onChange={(event) => select(event.currentTarget.selectedIndex)}
        >
          {packs.map((pack) => (
            <option key={pack.id} value={pack.id}>{displayName(pack)}</option>
          ))}
        </select>
        <div
          ref={ref}
          className="pack-rows"
          role="group"
          aria-label={t('选择布局包')}
          onKeyDown={(e) => {
            if (e.key === 'ArrowLeft' || e.key === 'ArrowRight') {
              e.preventDefault();
              select(index + (e.key === 'ArrowRight' ? 1 : -1));
            }
          }}
        >
          {packs.slice(start, start + rows).map((pack, offset) => (
            <button
              key={pack.id}
              disabled={busy}
              aria-pressed={pack.id === selected?.id}
              onClick={() => select(start + offset)}
            >
              <span>{displayName(pack)}</span>
              {pack.id === activeId && <Icon name="check" />}
            </button>
          ))}
        </div>
        <PackArrows layouts index={index} total={packs.length} change={select} disabled={!!busy} />
        <div className="pack-tools">
          <Button
            variant="ghost"
            symbol="plus"
            disabled={busy}
            onClick={() => {
              setConfirm(undefined);
              setMode('create');
            }}
          >
            {t('新建')}
          </Button>
          <Button
            variant="ghost"
            symbol="folder"
            disabled={busy}
            onClick={() => {
              setConfirm(undefined);
              setMode('import');
            }}
          >
            {t('导入')}
          </Button>
        </div>
      </aside>
      <article className="pack-detail">
        {mode === 'create' ? (
          <NewPackForm
            disabled={!!busy}
            onSave={(details) => void run('save', details)}
            onCancel={() => setMode('browse')}
          />
        ) : mode === 'import' || mode === 'export' ? (
          <PackFiles
            key={mode}
            exporting={mode === 'export'}
            name={selected?.name || ''}
            busy={!!busy}
            choose={(file) => void run(mode, file)}
            cancel={() => setMode('browse')}
          />
        ) : error ? (
          <div role="alert">
            {t(error)} <Button onClick={() => setGeneration((v) => v + 1)}>{t('刷新')}</Button>
          </div>
        ) : !selected ? (
          <div className="pack-empty">
            <p role="status">
              {t(loading ? '正在读取布局包…' : '尚无布局包。保存当前布局，或导入他人分享的 ZIP。')}
            </p>
          </div>
        ) : mode === 'info' ? (
          <div className="pack-info">
            <div className="pack-line">
              <h2>{t('布局说明')}</h2>
              <Button onClick={() => setMode('browse')}>{t('返回')}</Button>
            </div>
            <div className="pack-notes" tabIndex={0} role="region" aria-label={t('布局说明')}>
              {info}
            </div>
          </div>
        ) : (
          <div className="pack-summary">
            <div className="pack-detail-controls">
            <div className="pack-line">
              <h2 title={displayName(selected)}>{displayName(selected)}</h2>
              {activeId === selected.id && <small className="pack-applied">{t('已应用')}</small>}
            </div>
            <div className="pack-meta">
                <span>
                  {t('作者')} · {author}
                </span>
                <span>
                  {t('版本')} · {version}
                </span>
            </div>
            <div className="pack-preview-settings">
              <label className="preview-background-toggle">
                {t('控件纹理')}
                <select aria-label={t('控件纹理')} value={textureSource} disabled={busy}
                  onChange={(event) => void selectTextureSource(event.target.value)}>
                  <option value="drawn">{t('PC 纹理')}</option>
                  <option value="calamity">{t('灾厄纹理')}</option>
                  <option value="pe" disabled={!hasPeArt}>{t(hasPeArt ? 'PE 纹理' : 'PE 纹理（需先转换）')}</option>
                </select>
              </label>
              <label className="preview-background-toggle">
                {t('显示游戏背景')}
                <Switch
                  checked={showGameBackground}
                  onChange={changeGameBackground}
                  label={t('显示游戏背景')}
                />
              </label>
            </div>
            <button
              className="pack-blurb"
              onClick={() => setMode('info')}
              aria-label={t('布局说明')}
            >
              {warning && <Icon name="info" />}
              <span>{description}</span>
              <Icon name="chevron" />
            </button>
            <p>{t('在游戏的自定义布局中选中控件，点「更多属性」即可调整。')}</p>
            {confirm ? (
              <div className="pack-confirm">
                <span>
                  {t(confirm.action === 'delete' ? '删除这个布局包？' : '用此包替换当前布局？')}
                </span>
                <Button variant="primary" disabled={busy} onClick={() => void run(confirm.action)}>
                  {t('确认')}
                </Button>
                <Button onClick={() => setConfirm(undefined)}>{t('取消')}</Button>
              </div>
            ) : (
              <div className="pack-commandbar">
                <Button
                  variant="primary"
                  disabled={busy}
                  onClick={() => setConfirm({ action: 'apply', id: selected.id })}
                >
                  {t('应用')}
                </Button>

              </div>
            )}
            </div>
            <div className="pack-detail-preview">
            <div className="pack-art">
              <LayoutThumbnail
                showGameBackground={showGameBackground}
                key={selected.id}
                id={selected.id}
                revision={generation}
              />
            </div>
              {!confirm && (
                <div className="pack-file-actions" role="group" aria-label={t('控制布局包')}>
                  <IconButton
                    symbol="export"
                    label={t('导出')}
                    disabled={busy}
                    onClick={() => setMode('export')}
                  />
                  <IconButton
                    symbol="copy"
                    label={t('复制文件')}
                    disabled={busy}
                    onClick={() => void run('copy')}
                  />
                  <IconButton
                    symbol="trash"
                    label={t('删除')}
                    disabled={busy}
                    onClick={() => setConfirm({ action: 'delete', id: selected.id })}
                  />
                </div>
              )}
            </div>
          </div>
        )}
      </article>
    </section>
  );
}
