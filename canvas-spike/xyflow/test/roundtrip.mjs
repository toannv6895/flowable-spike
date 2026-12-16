// Round-trip + parse-validate bằng moddle (Node, không cần browser/Java).
import fs from 'node:fs';
import { exportBpmn, importBpmn, validateBpmn } from '../src/bpmnXml.js';
import { exportCmmn, importCmmn, validateCmmn } from '../src/cmmnXml.js';
import { sampleBpmn, sampleCmmn } from '../src/sample.js';

let pass = 0, fail = 0;
const check = (name, cond, extra = '') => {
  console.log(`${cond ? 'PASS' : 'FAIL'} ${name}${extra ? ' — ' + extra : ''}`);
  cond ? pass++ : fail++;
};

// ---- BPMN ----
const b = sampleBpmn();
const xml1 = await exportBpmn(b.nodes, b.edges);
fs.mkdirSync('evidence', { recursive: true });
fs.writeFileSync('evidence/bpmn-export.xml', xml1);
for (const s of ['<bpmn:userTask', 'flowable:assignee="olivia"', 'sr:reference',
  'formKey="loanReviewForm"', 'slaKey="loanApplicationSLA"', 'serviceKey="creditScoring"',
  '<bpmn:boundaryEvent', 'attachedToRef="reviewTask"', '>PT4H</bpmn:timeDuration>',
  '>${approved == true}</bpmn:conditionExpression>',
  'default="flow5"', '<bpmndi:BPMNShape', '<bpmndi:BPMNEdge', '<dc:Bounds'])
  check(`bpmn xml chứa ${s}`, xml1.includes(s));

const w1 = await validateBpmn(xml1);
check('bpmn moddle parse 0 warning', w1.length === 0, JSON.stringify(w1.map(w => w.message)));

const back = await importBpmn(xml1);
check('bpmn import đủ node/edge', back.nodes.length === 7 && back.edges.length === 6,
  `${back.nodes.length} node, ${back.edges.length} edge`);
const task = back.nodes.find(n => n.id === 'reviewTask');
check('bpmn import giữ formKey/slaKey/assignee',
  task.data.formKey === 'loanReviewForm' && task.data.slaKey === 'loanApplicationSLA' &&
  task.data.assignee === 'olivia');
const boundary = back.nodes.find(n => n.id === 'slaTimer');
check('bpmn import boundary gắn parent + timer',
  boundary.parentId === 'reviewTask' && boundary.data.timer === 'PT4H' &&
  Math.abs(boundary.position.x - 57) < 1 && Math.abs(boundary.position.y - 52) < 1,
  JSON.stringify(boundary.position));
const cond = back.edges.find(e => e.id === 'flow3');
check('bpmn import giữ condition', cond.data.condition === '${approved == true}');

const xml2 = await exportBpmn(back.nodes, back.edges, back.processId);
for (const s of ['formKey="loanReviewForm"', 'serviceKey="creditScoring"',
  'attachedToRef="reviewTask"', '${approved == true}', '<bpmndi:BPMNShape'])
  check(`bpmn round-trip lần 2 còn ${s}`, xml2.includes(s));
check('bpmn round-trip XML ổn định (xml1==xml2)', xml1 === xml2);

// ---- CMMN ----
const c = sampleCmmn();
const cxml1 = await exportCmmn(c.nodes, c.edges);
fs.writeFileSync('evidence/cmmn-export.xml', cxml1);
for (const s of ['<cmmn:case', '<cmmn:stage', '<cmmn:humanTask', '<cmmn:userEventListener',
  '<cmmn:sentry', '<cmmn:planItemOnPart', '<cmmn:standardEvent>occur</cmmn:standardEvent>', '<cmmn:entryCriterion',
  'sr:reference', 'formKey="loanApproveForm"', '<cmmndi:CMMNShape', '<cmmndi:CMMNEdge'])
  check(`cmmn xml chứa ${s}`, cxml1.includes(s));

const w2 = await validateCmmn(cxml1);
check('cmmn moddle parse 0 warning', w2.length === 0, JSON.stringify(w2.map(w => w.message)));

const cback = await importCmmn(cxml1);
check('cmmn import đủ node/edge', cback.nodes.length === 3 && cback.edges.length === 1,
  `${cback.nodes.length} node, ${cback.edges.length} edge`);
const human = cback.nodes.find(n => n.id === 'approveTask');
check('cmmn import human trong stage + formKey',
  human.parentId === 'loanStage' && human.data.formKey === 'loanApproveForm');
check('cmmn import sentry edge đúng chiều',
  cback.edges[0].source === 'docsReceived' && cback.edges[0].target === 'approveTask');

const cxml2 = await exportCmmn(cback.nodes, cback.edges, cback.caseId);
check('cmmn round-trip XML ổn định (xml1==xml2)', cxml1 === cxml2,
  cxml1 === cxml2 ? '' : 'khác nhau, xem evidence/cmmn-export.xml');

// ---- XML hỏng phải bị bắt ----
let threw = false;
try { await importBpmn('<not-xml'); } catch { threw = true; }
check('bpmn import XML hỏng throw', threw);

console.log(`\nRESULT ${pass} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
