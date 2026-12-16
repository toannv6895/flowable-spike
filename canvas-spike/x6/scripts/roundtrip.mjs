import fs from 'fs';
import { seedBpmn, seedCmmn, exportBpmn, importBpmn, exportCmmn, importCmmn } from '../src/model.js';
const check = (name, cond) => { console.log((cond ? 'PASS' : 'FAIL'), name); if (!cond) process.exitCode = 1; };
const main = async () => {

// BPMN: export -> parse -> import -> re-export, extension + DI must survive
const xml1 = await exportBpmn(seedBpmn());
fs.writeFileSync('evidence/bpmn-export.xml', xml1);
const imp = await importBpmn(xml1);
const xml2 = await exportBpmn(imp.model);
check('bpmn parse warnings=0', imp.warnings.length === 0);
for (const s of ['sr:reference', 'formKey="loanApplication"', 'slaKey="loanApplicationSLA"',
  'serviceKey="customerService"', 'flowable:assignee="${initiator}"', 'flowable:delegateExpression',
  'attachedToRef="formTask"', 'PT4H', '${amount &gt; 1000}', 'bpmndi:BPMNShape', 'bpmndi:BPMNEdge'])
  check(`bpmn xml contains ${s}`, xml1.includes(s));
for (const s of ['formKey="loanApplication"', 'slaKey="loanApplicationSLA"', 'serviceKey="customerService"', 'attachedToRef="formTask"'])
  check(`bpmn round-trip keeps ${s}`, xml2.includes(s));
const ut = imp.model.nodes.find((n) => n.id === 'formTask');
check('bpmn import props', ut.props.formKey === 'loanApplication' && ut.props.slaKey === 'loanApplicationSLA' && ut.props.assignee === '${initiator}');
check('bpmn import DI bounds', ut.x === 190 && ut.y === 176);
check('bpmn import boundary parent', imp.model.nodes.find((n) => n.kind === 'boundary').parent === 'formTask');
check('bpmn import condition', imp.model.edges.find((e) => e.id === 'f3').props.condition === '${amount > 1000}');

// CMMN
const cxml1 = await exportCmmn(seedCmmn());
fs.writeFileSync('evidence/cmmn-export.xml', cxml1);
const cimp = await importCmmn(cxml1);
const cxml2 = await exportCmmn(cimp.model);
check('cmmn parse warnings=0', cimp.warnings.length === 0);
for (const s of ['cmmn:stage', 'cmmn:humanTask', 'cmmn:userEventListener', 'cmmn:sentry',
  'entryCriterion', 'sentryRef="entrySentry"', 'sourceRef="pi_eventListener"', 'occur', 'cmmndi:CMMNShape'])
  check(`cmmn xml contains ${s}`, cxml1.includes(s));
check('cmmn round-trip sentryRef', cxml2.includes('sentryRef="entrySentry"'));
check('cmmn import nodes', cimp.model.nodes.length === 4 && cimp.model.edges.length === 2);
check('cmmn import stage parent', cimp.model.nodes.find((n) => n.id === 'humanTask').parent === 'stage');
console.log('bpmn xml bytes', xml1.length, '| cmmn xml bytes', cxml1.length);
};
main().catch((e)=>{console.error(e);process.exitCode=1;});
