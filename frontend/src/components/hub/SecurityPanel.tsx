import { t as tr } from '../../i18n';
import { ReactNode, useState } from 'react';
import { Segmented } from 'antd';
import {
  KeyOutlined, LockOutlined, TeamOutlined, UserOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import {
  canWriteSecurityTab, usePermissions, visibleSecurityTabs,
} from '../../api/rbacPermissions';
import { OAuthClientsPanel } from './OAuthClientsPanel';
import { RolesPanel } from './RolesPanel';
import { PersonaPanel } from './PersonaPanel';
import { SecretsPanel } from './SecretsPanel';

// Section Bảo mật: Vai trò (RBAC) + OAuth client + Bí mật.
// Reader không thấy section; fine-grained chỉ thấy panel mình có quyền.

type SecurityTab = 'roles' | 'personas' | 'oauth' | 'secrets';

export function SecurityPanel({ identity }: { identity: Identity }) {
  const { permissions } = usePermissions(identity);
  const tabs = visibleSecurityTabs(permissions);
  const showRoles = tabs.includes('roles');
  const showOAuth = tabs.includes('oauth');
  const showSecrets = tabs.includes('secret');
  const visible: SecurityTab[] = [
    ...(showRoles ? ['roles' as const] : []),
    ...(showRoles ? ['personas' as const] : []),
    ...(showOAuth ? ['oauth' as const] : []),
    ...(showSecrets ? ['secrets' as const] : []),
  ];
  const [tab, setTab] = useState<SecurityTab>(visible[0] ?? 'roles');
  const active: SecurityTab = visible.includes(tab)
    ? tab : (visible[0] ?? 'roles');
  const label = (icon: ReactNode, text: string) => (
    <span style={{
      display: 'inline-flex', alignItems: 'center', gap: 6,
    }}>
      {icon}{text}
    </span>
  );
  const options = [
    ...(showRoles ? [{
      value: 'roles',
      label: label(<TeamOutlined aria-hidden />,
        tr('hub.securityRoles')),
    }] : []),
    ...(showRoles ? [{
      value: 'personas',
      label: label(<UserOutlined aria-hidden />,
        tr('hub.securityPersonas')),
    }] : []),
    ...(showOAuth ? [{
      value: 'oauth',
      label: label(<KeyOutlined aria-hidden />,
        tr('hub.securityOauth')),
    }] : []),
    ...(showSecrets ? [{
      value: 'secrets',
      label: label(<LockOutlined aria-hidden />,
        tr('hub.securitySecrets')),
    }] : []),
  ];
  return (
    <section className="hub-panel" aria-label={tr('hub.sectionSecurity')}>
      {options.length > 1 && (
        <div style={{ overflowX: 'auto', marginBottom: 12 }}>
          <Segmented value={active}
            aria-label={tr('hub.sectionSecurity')}
            onChange={(value) => setTab(value as SecurityTab)}
            options={options} />
        </div>
      )}
      {active === 'roles' && showRoles && (
        <RolesPanel identity={identity}
          canWrite={canWriteSecurityTab(permissions, 'roles')} />
      )}
      {active === 'personas' && showRoles && (
        <PersonaPanel identity={identity}
          canWrite={canWriteSecurityTab(permissions, 'roles')} />
      )}
      {active === 'oauth' && showOAuth && (
        <OAuthClientsPanel identity={identity}
          canWrite={canWriteSecurityTab(permissions, 'oauth')} />
      )}
      {active === 'secrets' && showSecrets && (
        <SecretsPanel identity={identity}
          canWrite={canWriteSecurityTab(permissions, 'secret')} />
      )}
    </section>
  );
}
