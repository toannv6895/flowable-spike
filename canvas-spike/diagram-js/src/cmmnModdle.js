// cmmn-moddle@5.0.0 ships a broken ESM entry (extensionless imports, nested old
// moddle) that fails in Node 24; Vite resolves it, Node does not. Workaround:
// same schemas (vendored, MIT) on top of current moddle + moddle-xml, mirroring
// bpmn-moddle's fromXML/toXML wrapper. ~30 LOC of glue we would not need for BPMN.
import { Moddle } from 'moddle';
import { Reader, Writer } from 'moddle-xml';
import cmmn from './cmmn-schema/cmmn.js';
import cmmndi from './cmmn-schema/cmmndi.js';
import dc from './cmmn-schema/dc.js';
import di from './cmmn-schema/di.js';

export default class CmmnModdle extends Moddle {
  constructor(additionalPackages = {}) {
    super({ cmmn, cmmndi, dc, di, ...additionalPackages });
  }
  fromXML(xmlStr) {
    const reader = new Reader({ model: this, lax: true });
    return reader.fromXML(xmlStr, reader.handler('cmmn:Definitions'));
  }
  toXML(element, options) {
    const writer = new Writer(options);
    return Promise.resolve(writer.toXML(element));
  }
}
