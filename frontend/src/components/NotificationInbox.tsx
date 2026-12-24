import { useCallback, useEffect, useState } from 'react';
import { Badge, Button, List, Popover } from 'antd';
import { BellOutlined } from '@ant-design/icons';
import { formatDateTime, t as tr } from '../i18n';
import type { Identity } from '../api/types';
import { workApi } from '../formspike/api';
import { isRecord } from '../formspike/normalize';
import { Btn } from '../ui';

type Row = Record<string, unknown>;

/** Chuông thông báo nội bộ: đơn chờ duyệt, đã duyệt/từ chối/huỷ. */
export function NotificationInbox({ identity }: {
  identity: Identity;
}) {
  const [items, setItems] = useState<Row[]>([]);
  const [unread, setUnread] = useState(0);

  const load = useCallback(async () => {
    try {
      const result = await workApi.notificationInbox(identity);
      setItems(Array.isArray(result.items)
        ? result.items.filter(isRecord) : []);
      setUnread(Number(result.unreadCount ?? 0));
    } catch {
      setItems([]);
      setUnread(0);
    }
  }, [identity]);

  useEffect(() => { void load(); }, [load]);

  const markRead = async (id: string) => {
    try {
      const result = await workApi.notificationRead(identity, id);
      setUnread(Number(result.unreadCount ?? 0));
      await load();
    } catch {
      // Đọc thông báo lỗi không chặn Work.
    }
  };

  const content = items.length === 0
    ? <p className="muted">{tr('work.noNotifications')}</p>
    : (
      <List size="small" style={{ width: 360, maxHeight: 420,
        overflow: 'auto' }}
        dataSource={items}
        renderItem={(item) => (
          <List.Item
            actions={!item.readAt ? [(
              <Btn key="read" variant="ghost"
                onClick={() => void markRead(String(item.id))}>
                {tr('work.markRead')}
              </Btn>
            )] : []}>
            <List.Item.Meta
              title={String(item.title ?? '—')}
              description={(
                <>
                  <div>{String(item.body ?? '')}</div>
                  <span className="muted">
                    {item.createdAt
                      ? formatDateTime(
                          new Date(String(item.createdAt)), {
                            day: '2-digit', month: '2-digit',
                            hour: '2-digit', minute: '2-digit',
                          })
                      : ''}
                  </span>
                </>
              )} />
          </List.Item>
        )} />
    );

  return (
    <Popover trigger="click" placement="bottomRight" content={content}
      title={tr('work.notifications')}
      onOpenChange={(open) => { if (open) void load(); }}>
      <Button type="text" aria-label={tr('work.notifications')}
        icon={(
          <Badge count={unread} size="small">
            <BellOutlined aria-hidden />
          </Badge>
        )}>
        {tr('work.notifications')}
      </Button>
    </Popover>
  );
}
