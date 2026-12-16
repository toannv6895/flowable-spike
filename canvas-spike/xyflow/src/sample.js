// Graph mẫu dùng chung cho UI + test round-trip.
const n = (id, type, x, y, w, h, data, extra = {}) =>
  ({ id, type, position: { x, y }, style: { width: w, height: h }, data, ...extra });

export const sampleBpmn = () => ({
  nodes: [
    n('start', 'bpmn', 40, 187, 36, 36, { kind: 'start', label: 'Start' }),
    n('reviewTask', 'bpmn', 150, 170, 150, 70, { kind: 'userTask', label: 'Review loan',
      assignee: 'olivia', formKey: 'loanReviewForm', slaKey: 'loanApplicationSLA' }),
    n('gateway', 'bpmn', 400, 177, 56, 56, { kind: 'gateway', label: 'Approved?' }),
    n('scoreService', 'bpmn', 540, 170, 150, 70, { kind: 'serviceTask', label: 'Score credit',
      serviceKey: 'creditScoring' }),
    n('end', 'bpmn', 790, 320, 36, 36, { kind: 'end', label: 'End' }),
    n('endEscalated', 'bpmn', 207, 330, 36, 36, { kind: 'end', label: 'Escalated' }),
    n('slaTimer', 'bpmn', 57, 52, 36, 36, { kind: 'boundary', label: 'SLA 4h',
      timer: 'PT4H', attachedTo: 'reviewTask' }, { parentId: 'reviewTask' })
  ],
  edges: [
    { id: 'flow1', source: 'start', target: 'reviewTask', data: {} },
    { id: 'flow2', source: 'reviewTask', target: 'gateway', data: {} },
    { id: 'flow3', source: 'gateway', target: 'scoreService', label: 'yes',
      data: { condition: '${approved == true}' } },
    { id: 'flow4', source: 'scoreService', target: 'end', data: {} },
    { id: 'flow5', source: 'gateway', target: 'end', label: 'no', data: {} },
    { id: 'flow6', source: 'slaTimer', target: 'endEscalated', data: {} }
  ]
});

export const sampleCmmn = () => ({
  nodes: [
    n('loanStage', 'cmmn', 60, 60, 620, 340, { kind: 'stage', label: 'Loan handling' }),
    n('approveTask', 'cmmn', 340, 110, 170, 80, { kind: 'humanTask', label: 'Approve loan',
      formKey: 'loanApproveForm', slaKey: 'loanApplicationSLA' }, { parentId: 'loanStage' }),
    n('docsReceived', 'cmmn', 70, 110, 130, 80, { kind: 'userEvent', label: 'Documents received' },
      { parentId: 'loanStage' })
  ],
  edges: [
    { id: 'sentry1', source: 'docsReceived', target: 'approveTask', label: 'docsSentry',
      data: { standardEvent: 'occur' } }
  ]
});
