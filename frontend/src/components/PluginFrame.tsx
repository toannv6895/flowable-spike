import { useEffect, useRef, useState } from 'react';
import {
  buildPluginSrcdoc, filterDataByPermissions, PluginManifest,
  validatePluginManifest,
} from '../formspike/plugins';

/**
 * R51 host sandbox plugin: iframe srcdoc sandbox="allow-scripts"
 * (không allow-same-origin nên plugin ở origin mờ, không chạm DOM
 * host/token). Giao tiếp postMessage: host gửi model {props, data
 * đã lọc theo dataPermissions}; nhận chỉ khi event.source đúng
 * contentWindow của iframe này + source tag + pluginId khớp.
 * Plugin lỗi/timeout hiện trạng thái lỗi trong khung, không vỡ
 * designer. Prototype mock — catalog/code phía backend chờ Olivia.
 */
export interface PluginHostEvent {
  pluginId: string;
  event: string;
  payload: Record<string, unknown>;
}

const READY_TIMEOUT_MS = 2500;

export function PluginFrame({ plugin, props, data, onEvent }: {
  plugin: PluginManifest;
  props: Record<string, unknown>;
  data?: Record<string, unknown>;
  onEvent?: (event: PluginHostEvent) => void;
}) {
  const frameRef = useRef<HTMLIFrameElement | null>(null);
  const [status, setStatus] = useState<'loading' | 'ready' | 'error'>(
    'loading');
  const [error, setError] = useState('');
  const manifestErrors = validatePluginManifest(plugin);
  const modelRef = useRef({ props, data });
  modelRef.current = { props, data };
  const onEventRef = useRef(onEvent);
  onEventRef.current = onEvent;

  const sendModel = () => {
    const frame = frameRef.current;
    if (!frame?.contentWindow) return;
    const { props: currentProps, data: currentData } = modelRef.current;
    frame.contentWindow.postMessage({
      source: 'flowable-host',
      type: 'plugin:model',
      pluginId: plugin.id,
      model: {
        props: currentProps,
        data: filterDataByPermissions(
          currentData ?? plugin.sampleData, plugin.dataPermissions),
      },
    }, '*');
  };

  useEffect(() => {
    setStatus(manifestErrors.length ? 'error' : 'loading');
    setError(manifestErrors.join('; '));
    if (manifestErrors.length) return undefined;
    const timer = window.setTimeout(() => {
      setStatus((prev) => {
        if (prev === 'ready') return prev;
        setError('Plugin không phản hồi (timeout)');
        return 'error';
      });
    }, READY_TIMEOUT_MS);
    const onMessage = (event: MessageEvent) => {
      // Origin của sandbox mờ là 'null' — kiểm source window thay vì
      // origin, kèm tag + pluginId để không nhận message lạ.
      if (event.source !== frameRef.current?.contentWindow) return;
      const payload = event.data as {
        source?: string; type?: string; event?: string;
        payload?: Record<string, unknown>; message?: string;
      } | null;
      if (!payload || payload.source !== 'flowable-plugin') return;
      if (payload.type === 'plugin:ready') {
        window.clearTimeout(timer);
        setStatus('ready');
        sendModel();
      } else if (payload.type === 'plugin:error') {
        window.clearTimeout(timer);
        setStatus('error');
        setError(payload.message ?? 'Plugin lỗi');
      } else if (payload.type === 'plugin:event' && payload.event) {
        onEventRef.current?.({
          pluginId: plugin.id, event: payload.event,
          payload: payload.payload ?? {},
        });
      }
    };
    window.addEventListener('message', onMessage);
    return () => {
      window.clearTimeout(timer);
      window.removeEventListener('message', onMessage);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [plugin.id, plugin.version, plugin.code]);

  useEffect(() => {
    if (status === 'ready') sendModel();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [JSON.stringify(props), JSON.stringify(data ?? null), status]);

  return (
    <span className="builder-plugin-frame" data-plugin-frame={plugin.id}
      data-plugin-status={status}>
      {status === 'error' ? (
        <span className="builder-plugin-error" role="alert"
          data-plugin-error={plugin.id}>
          Plugin lỗi: {error}
        </span>
      ) : (
        <iframe
          ref={frameRef}
          title={plugin.name.vi}
          sandbox="allow-scripts"
          srcDoc={buildPluginSrcdoc(plugin)}
          className="builder-plugin-iframe"
          data-plugin-iframe={plugin.id}
          onLoad={sendModel}
        />
      )}
    </span>
  );
}
