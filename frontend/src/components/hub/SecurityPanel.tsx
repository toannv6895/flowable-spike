import { t as tr } from '../../i18n';
import { ReactNode, useState } from 'react';
import { Segmented } from 'antd';
import { KeyOutlined, LockOutlined } from '@ant-design/icons';
import { Identity } from '../../api/types';
import {
  canSeeSecurityPanel, canWriteSecurityPanel,
} from './logic';
import { OAuthClientsPanel } from './OAuthClientsPanel';
import { SecretsPanel } from './SecretsPanel';

// Section Bảo mật (design §5.1): OAuth client + Bí mật. Reader
// không thấy section; fine-grained chỉ thấy panel mình có quyền.

type SecurityTab = 'oauth' | 'secrets';

export function SecurityPanel({ identity }: { identity: Identity }) {
  const showOAuth = canSeeSecurityPanel(identity.groups, 'oauth');
  const showSecrets = canSeeSecurityPanel(identity.groups, 'secret');
  const [tab, setTab] = useState<SecurityTab>(
    showOAuth ? 'oauth' : 'secrets');
  const active: SecurityTab = tab === 'oauth' && showOAuth
    ? 'oauth' : 'secrets';
  const label = (icon: ReactNode, text: string) => (
    <span style={{
      display: 'inline-flex', alignItems: 'center', gap: 6,
    }}>
      {icon}{text}
    </span>
  );
  return (
    <section className="hub-panel" aria-label={tr('hub.sectionSecurity')}>
      {showOAuth && showSecrets && (
        <div style={{ overflowX: 'auto', marginBottom: 12 }}>
          <Segmented value={active}
            aria-label={tr('hub.sectionSecurity')}
            onChange={(value) => setTab(value as SecurityTab)}
            options={[
              {
                value: 'oauth',
                label: label(<KeyOutlined aria-hidden />,
                  tr('hub.securityOauth')),
              },
              {
                value: 'secrets',
                label: label(<LockOutlined aria-hidden />,
                  tr('hub.securitySecrets')),
              },
            ]} />
        </div>
      )}
      {active === 'oauth' && showOAuth && (
        <OAuthClientsPanel identity={identity}
          canWrite={canWriteSecurityPanel(identity.groups, 'oauth')} />
      )}
      {active === 'secrets' && showSecrets && (
        <SecretsPanel identity={identity}
          canWrite={canWriteSecurityPanel(identity.groups, 'secret')} />
      )}
    </section>
  );
}
