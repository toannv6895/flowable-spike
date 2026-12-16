// cmmn-moddle@5.0.0 ships a broken ESM entry (extensionless imports, nested
// old moddle) that fails in Node/bundlers without extension resolution.
// Workaround (adapt từ spike canvas-spike/diagram-js): same schemas vendored
// (MIT, ./cmmn-schema) on top of current moddle + moddle-xml, mirroring
// bpmn-moddle's fromXML/toXML wrapper.
import { Moddle } from 'moddle';
import { Reader, Writer } from 'moddle-xml';
import cmmn from './cmmn-schema/cmmn';
import cmmndi from './cmmn-schema/cmmndi';
import dc from './cmmn-schema/dc';
import di from './cmmn-schema/di';

/* eslint-disable @typescript-eslint/no-explicit-any */
export type ModdleElement = any;

export default class CmmnModdle extends Moddle {
  constructor(additionalPackages: Record<string, unknown> = {}) {
    super({ cmmn, cmmndi, dc, di, ...additionalPackages } as any);
  }

  fromXML(xmlStr: string): Promise<{ rootElement: ModdleElement }> {
    const reader = new Reader({ model: this, lax: true });
    return reader.fromXML(xmlStr, reader.handler('cmmn:Definitions')) as Promise<{
      rootElement: ModdleElement;
    }>;
  }

  toXML(
    element: ModdleElement, options?: { format?: boolean },
  ): Promise<{ xml: string }> {
    const writer = new Writer(options);
    return Promise.resolve(writer.toXML(element));
  }
}
