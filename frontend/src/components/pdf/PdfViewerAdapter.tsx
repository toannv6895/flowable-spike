import { t as tr } from '../../i18n';
import { useEffect, useRef, useState } from 'react';
import { Alert, Button, Space, Spin, Tooltip, Typography } from 'antd';
import {
  FilePdfOutlined, LeftOutlined, RightOutlined, ZoomInOutlined,
  ZoomOutOutlined,
} from '@ant-design/icons';
import { Document, Page, pdfjs } from 'react-pdf';

// PDF adapter (P0 elements): react-pdf 11.1.0 (MIT) + pdfjs-dist
// 6.5.438 (Apache-2.0), both pinned exact in package.json. This module
// is only reached through React.lazy in AntdDisplay, so the PDF engine
// and its worker stay out of the main bundle until a pdfViewer renders.
// Worker is self-hosted from the pinned package, never a CDN.
pdfjs.GlobalWorkerOptions.workerSrc = new URL(
  'pdfjs-dist/build/pdf.worker.min.mjs', import.meta.url,
).toString();

const ZOOM_STEPS = [0.5, 0.75, 1, 1.25, 1.5, 2, 3];

export default function PdfViewerAdapter(props: {
  src: string;
  height: number;
  toolbar: boolean;
  initialPage: number;
  label: string;
}) {
  const [numPages, setNumPages] = useState(0);
  const [page, setPage] = useState(props.initialPage);
  const [zoomIndex, setZoomIndex] = useState(2);
  const [failed, setFailed] = useState(false);
  const [width, setWidth] = useState(0);
  const boxRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    setPage(props.initialPage);
    setNumPages(0);
    setFailed(false);
  }, [props.src, props.initialPage]);

  useEffect(() => {
    const box = boxRef.current;
    if (!box) return undefined;
    const observer = new ResizeObserver(() => {
      setWidth(Math.max(0, box.clientWidth - 16));
    });
    observer.observe(box);
    return () => observer.disconnect();
  }, []);

  const zoom = ZOOM_STEPS[zoomIndex];
  const pageWidth = width > 0 ? Math.floor(width * zoom) : undefined;
  return (
    <Space orientation="vertical" style={{ width: '100%' }} size={4}>
      {props.toolbar && numPages > 0 && (
        <Space size={4} data-testid="pdf-toolbar">
          <Tooltip title={tr('common.previousPage')}>
            <Button size="small" type="text" icon={<LeftOutlined />}
              aria-label={tr('common.previousPage')} disabled={page <= 1}
              onClick={() => setPage((p) => Math.max(1, p - 1))} />
          </Tooltip>
          <Typography.Text type="secondary">
            {page}/{numPages}
          </Typography.Text>
          <Tooltip title={tr('common.nextPage')}>
            <Button size="small" type="text" icon={<RightOutlined />}
              aria-label={tr('common.nextPage')}
              disabled={page >= numPages}
              onClick={() => setPage((p) => Math.min(numPages, p + 1))} />
          </Tooltip>
          <Tooltip title={tr('common.zoomOut')}>
            <Button size="small" type="text" icon={<ZoomOutOutlined />}
              aria-label={tr('common.zoomOut')} disabled={zoomIndex <= 0}
              onClick={() => setZoomIndex((i) => Math.max(0, i - 1))} />
          </Tooltip>
          <Typography.Text type="secondary">
            {Math.round(zoom * 100)}%
          </Typography.Text>
          <Tooltip title={tr('common.zoomIn')}>
            <Button size="small" type="text" icon={<ZoomInOutlined />}
              aria-label={tr('common.zoomIn')}
              disabled={zoomIndex >= ZOOM_STEPS.length - 1}
              onClick={() => setZoomIndex(
                (i) => Math.min(ZOOM_STEPS.length - 1, i + 1))} />
          </Tooltip>
        </Space>
      )}
      <div ref={boxRef} data-testid="pdf-viewer"
        role="document" aria-label={props.label}
        style={{
          height: props.height, overflow: 'auto', width: '100%',
          display: 'flex', justifyContent: 'center',
        }}>
        {failed ? (props.height < 200 ? (
          <FilePdfOutlined aria-label={tr('form.pdfLoadFailed')}
            style={{ fontSize: 40, alignSelf: 'center' }} />
        ) : (
          <Alert type="error" message={tr('form.pdfLoadFailed')} />
        )) : (
          <Document
            file={props.src} suspense={false}
            loading={<Spin />}
            error={props.height < 200
              ? <FilePdfOutlined aria-label={tr('form.pdfLoadFailed')}
                  style={{ fontSize: 40 }} />
              : <Alert type="error" message={tr('form.pdfLoadFailed')} />}
            onLoadSuccess={({ numPages: total }) => {
              setNumPages(total);
              setPage((p) => Math.min(Math.max(1, p), total));
            }}
            onLoadError={() => setFailed(true)}
          >
            {numPages > 0 && (
              <Page pageNumber={page} width={pageWidth} suspense={false}
                renderAnnotationLayer={false} renderTextLayer={false} />
            )}
          </Document>
        )}
      </div>
    </Space>
  );
}
