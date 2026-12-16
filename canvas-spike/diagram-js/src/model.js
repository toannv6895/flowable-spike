// Shared graph model + moddle extension schemas (sr: / flowable:).
export const SR_MODDLE = {
  name: 'SR', prefix: 'sr', uri: 'http://orchestrate.example/sr',
  xml: { tagAlias: 'lowerCase' }, associations: [],
  types: [{
    name: 'Reference', superClass: ['Element'],
    properties: [
      { name: 'key', isAttr: true, type: 'String' },
      { name: 'formKey', isAttr: true, type: 'String' },
      { name: 'slaKey', isAttr: true, type: 'String' }
    ]
  }]
};

export const FLOWABLE_BPMN_MODDLE = {
  name: 'Flowable', prefix: 'flowable', uri: 'http://flowable.org/bpmn',
  xml: { tagAlias: 'lowerCase' }, associations: [],
  types: [
    { name: 'UserTask', extends: ['bpmn:UserTask'],
      properties: [{ name: 'assignee', isAttr: true, type: 'String' }] },
    { name: 'ServiceTask', extends: ['bpmn:ServiceTask'],
      properties: [{ name: 'delegateExpression', isAttr: true, type: 'String' }] }
  ]
};

export const FLOWABLE_CMMN_MODDLE = {
  name: 'Flowable', prefix: 'flowable', uri: 'http://flowable.org/cmmn',
  xml: { tagAlias: 'lowerCase' }, associations: [],
  types: [
    { name: 'HumanTask', extends: ['cmmn:HumanTask'],
      properties: [{ name: 'assignee', isAttr: true, type: 'String' }] }
  ]
};

export const BPMN_TYPES = {
  startEvent:      { label: 'Start',        w: 36,  h: 36 },
  userTask:        { label: 'User task',    w: 130, h: 80 },
  serviceTask:     { label: 'Service task', w: 130, h: 80 },
  exclusiveGateway:{ label: 'Gateway',      w: 50,  h: 50 },
  boundaryEvent:   { label: 'Boundary timer', w: 36, h: 36 },
  endEvent:        { label: 'End',          w: 36,  h: 36 }
};

export const CMMN_TYPES = {
  stage:            { label: 'Stage',       w: 440, h: 270 },
  humanTask:        { label: 'Human task',  w: 130, h: 80 },
  userEventListener:{ label: 'User event',  w: 120, h: 80 },
  sentry:           { label: 'Sentry',      w: 28,  h: 28 }
};

export function initialBpmn() {
  return {
    shapes: [
      { id: 'start', type: 'startEvent', x: 90, y: 160, props: { name: 'Start' } },
      { id: 'formTask', type: 'userTask', x: 210, y: 138,
        props: { name: 'Loan details', assignee: 'olivia', formKey: 'loanApplication', slaKey: 'loanApplicationSLA' } },
      { id: 'timer', type: 'boundaryEvent', x: 257, y: 200, host: 'formTask',
        props: { name: 'SLA timer', timer: 'PT4H' } },
      { id: 'gateway', type: 'exclusiveGateway', x: 430, y: 153, props: { name: 'Approved?' } },
      { id: 'serviceTask', type: 'serviceTask', x: 560, y: 138,
        props: { name: 'Customer service', srKey: 'customerService' } },
      { id: 'end', type: 'endEvent', x: 780, y: 160, props: { name: 'End' } },
      { id: 'escalated', type: 'endEvent', x: 430, y: 300, props: { name: 'Escalated' } }
    ],
    connections: [
      { id: 'f1', type: 'sequenceFlow', source: 'start', target: 'formTask', props: {} },
      { id: 'f2', type: 'sequenceFlow', source: 'formTask', target: 'gateway', props: {} },
      { id: 'f3', type: 'sequenceFlow', source: 'gateway', target: 'serviceTask',
        props: { name: 'yes', condition: '${approved}' } },
      { id: 'f4', type: 'sequenceFlow', source: 'serviceTask', target: 'end', props: {} },
      { id: 'f5', type: 'sequenceFlow', source: 'timer', target: 'escalated', props: {} },
      { id: 'f6', type: 'sequenceFlow', source: 'gateway', target: 'escalated',
        props: { name: 'no', condition: '${!approved}' } }
    ]
  };
}

export function initialCmmn() {
  return {
    shapes: [
      { id: 'stage', type: 'stage', x: 120, y: 90, props: { name: 'Review stage' } },
      { id: 'humanTask', type: 'humanTask', x: 190, y: 190, parent: 'stage',
        props: { name: 'Review loan', assignee: 'olivia' } },
      { id: 'eventListener', type: 'userEventListener', x: 400, y: 190, parent: 'stage',
        props: { name: 'Start review' } },
      { id: 'entrySentry', type: 'sentry', x: 356, y: 216, parent: 'stage',
        props: { name: 'entry', standardEvent: 'occur' } }
    ],
    connections: [
      { id: 'c1', type: 'onPart', source: 'eventListener', target: 'entrySentry', props: {} },
      { id: 'c2', type: 'entryCriteria', source: 'entrySentry', target: 'humanTask', props: {} }
    ]
  };
}
