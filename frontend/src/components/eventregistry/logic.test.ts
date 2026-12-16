import { describe, expect, it } from 'vitest';
import {
  defaultMappings,
  samplePayload,
  validateChannel,
  validateEvent,
  validateMapping,
} from './logic';
import { EventDefinition } from './types';

const loanApproved: EventDefinition = {
  key: 'loanApproved',
  name: 'Loan approved',
  fields: [
    { name: 'loanId', type: 'string', correlation: true },
    { name: 'approvedBy', type: 'string' },
    { name: 'amount', type: 'double' },
  ],
};

describe('validateEvent', () => {
  it('accepts a valid event', () => {
    expect(validateEvent(loanApproved)).toEqual([]);
  });

  it('reports duplicate, correlation type and dataDictionary problems', () => {
    const problems = validateEvent({
      key: 'bad',
      name: 'Bad',
      fields: [
        { name: 'a', type: 'json', correlation: true },
        { name: 'a', type: 'string' },
        { name: 'b', type: 'dataDictionary' },
      ],
    });
    expect(problems.map((p) => p.problemId)).toContain('correlationFieldTypeInvalid');
    expect(problems.map((p) => p.problemId)).toContain('fieldNameDuplicate');
    expect(problems.map((p) => p.problemId)).toContain('dataDictionaryKeyRequired');
  });
});

describe('validateChannel', () => {
  it('rejects plain secrets and missing kafka config', () => {
    const problems = validateChannel({
      key: 'bad', name: 'Bad', direction: 'inbound', type: 'kafka',
      eventKey: 'orderPlaced',
      options: { password: 'plain', concurrency: 'many' },
    });
    expect(problems.map((p) => p.problemId)).toContain('plainSecretNotAllowed');
    expect(problems.map((p) => p.problemId)).toContain('destinationRequired');
    expect(problems.map((p) => p.problemId)).toContain('concurrencyInvalid');
    // groupId is optional now: defaults to channelKey-tenant server-side.
    expect(problems.map((p) => p.problemId)).not.toContain('brokerOptionRequired');
  });

  it('accepts kafka inbound with topicPattern and no destination/groupId', () => {
    expect(validateChannel({
      key: 'k', name: 'K', direction: 'inbound', type: 'kafka',
      eventKey: 'orderPlaced', options: { topicPattern: 'orders-.*' },
    })).toEqual([]);
  });

  it('validates sqs/sns/email/camel and blocks plain secrets', () => {
    expect(validateChannel({
      key: 'q', name: 'Q', direction: 'inbound', type: 'sqs',
      eventKey: 'loanApproved', destination: 'loan-queue',
      options: { credentialsSecretRef: 'secret://aws', endpoint: 'http://localhost:4566' },
    })).toEqual([]);
    expect(validateChannel({
      key: 'q', name: 'Q', direction: 'outbound', type: 'sqs',
      destination: 'loan-queue', options: { accessKey: 'AKIAIOSFODNN7EXAMPLE' },
    }).map((p) => p.problemId)).toContain('plainSecretNotAllowed');
    expect(validateChannel({
      key: 't', name: 'T', direction: 'inbound', type: 'sns',
      destination: 'arn:aws:sns:eu-west-1:1:loans',
    }).map((p) => p.problemId)).toContain('directionNotSupported');
    expect(validateChannel({
      key: 'm', name: 'M', direction: 'inbound', type: 'email',
      destination: 'INBOX', options: { passwordSecretRef: 'plain' },
    }).map((p) => p.problemId)).toContain('channelOptionRequired');
    expect(validateChannel({
      key: 'c', name: 'C', direction: 'inbound', type: 'camel',
      destination: '/tmp/inbox', options: { component: 'file' },
    })).toEqual([]);
    expect(validateChannel({
      key: 'c', name: 'C', direction: 'outbound', type: 'camel',
      destination: 'loans', options: { component: 'azureServiceBus' },
    }).map((p) => p.problemId)).toContain('channelOptionRequired');
  });

  it('accepts internal channel with event key', () => {
    expect(validateChannel({
      key: 'in', name: 'In', direction: 'inbound', type: 'internal',
      eventKey: 'loanApproved',
    })).toEqual([]);
  });
});

describe('mapping helpers', () => {
  it('samplePayload fills correlation and typed values', () => {
    expect(samplePayload(loanApproved)).toEqual({
      loanId: 'loanId-001', approvedBy: 'sample', amount: 100.0,
    });
  });

  it('defaultMappings uses correlation for boundary and out for send', () => {
    const boundary = defaultMappings(loanApproved, 'bpmnBoundary');
    expect(boundary[0].direction).toBe('correlation');
    expect(boundary[0].expression).toBe('${loanId}');
    expect(boundary[1].direction).toBe('in');
    const send = defaultMappings(loanApproved, 'bpmnSend');
    expect(send.every((entry) => entry.direction === 'out')).toBe(true);
    const start = defaultMappings(loanApproved, 'bpmnStart');
    expect(start.every((entry) => entry.direction === 'in')).toBe(true);
  });

  it('validateMapping flags missing variable', () => {
    const problems = validateMapping({
      key: 'm', name: 'M', scope: 'bpmnStart', eventKey: 'loanApproved',
      mappings: [{ payloadField: 'loanId', direction: 'in' }],
    });
    expect(problems.map((p) => p.problemId)).toContain('mappingVariableRequired');
  });
});
