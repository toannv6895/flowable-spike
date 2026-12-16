package com.example.spike.modeling.domain;

/**
 * Seed definitions for the default tenant: the {@code loanDecision} DMN loan
 * decision table and the {@code loanApproval} BPMN process. Content is
 * the editor shape (DMN table / BPMN graph); XML is the matching engine
 * document and must deploy/evaluate/start on Flowable OSS as-is.
 */
public final class ModelingSeedDefinitions {

    public static final String DMN_KEY = "loanDecision";
    public static final String DMN_NAME = "Loan Decision";
    public static final String BPMN_KEY = "loanApproval";
    public static final String BPMN_NAME = "Loan Approval";

    public static final String DMN_CONTENT = """
            {
              "hitPolicy": "FIRST",
              "inputs": [
                {"id": "inputSalary", "label": "Salary", "expression": "salary", "typeRef": "number"},
                {"id": "inputRiskTier", "label": "Risk Tier", "expression": "riskTier", "typeRef": "string"}
              ],
              "outputs": [
                {"id": "outputApproved", "label": "Approved", "name": "approved", "typeRef": "boolean"},
                {"id": "outputDecision", "label": "Decision", "name": "decision", "typeRef": "string"}
              ],
              "rules": [
                {"id": "ruleApprove",
                 "inputEntries": [">= 1000", "!= \\"HIGH\\""],
                 "outputEntries": ["true", "\\"APPROVE\\""]},
                {"id": "ruleManualReview",
                 "inputEntries": ["-", "-"],
                 "outputEntries": ["false", "\\"MANUAL_REVIEW\\""]}
              ]
            }
            """;

    /**
     * Flowable DMN unary tests: {@code >= 1000} and {@code != "HIGH"} on the
     * input entries, literal output entries ({@code true}, {@code "APPROVE"}).
     */
    public static final String DMN_XML = """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="https://www.omg.org/spec/DMN/20191111/MODEL/"
                         id="riskDefinitions" name="Risk Definitions" namespace="http://example.com/spike">
              <decision id="loanDecision" name="Loan Decision">
                <decisionTable id="loanDecisionTable" hitPolicy="FIRST">
                  <input id="inputSalary" label="Salary">
                    <inputExpression id="inputExpressionSalary" typeRef="number">
                      <text>salary</text>
                    </inputExpression>
                  </input>
                  <input id="inputRiskTier" label="Risk Tier">
                    <inputExpression id="inputExpressionRiskTier" typeRef="string">
                      <text>riskTier</text>
                    </inputExpression>
                  </input>
                  <output id="outputApproved" label="Approved" name="approved" typeRef="boolean"/>
                  <output id="outputDecision" label="Decision" name="decision" typeRef="string"/>
                  <rule id="ruleApprove">
                    <inputEntry id="inputEntrySalaryApprove"><text>&gt;= 1000</text></inputEntry>
                    <inputEntry id="inputEntryRiskTierApprove"><text>!= "HIGH"</text></inputEntry>
                    <outputEntry id="outputEntryApproved"><text>true</text></outputEntry>
                    <outputEntry id="outputEntryApprove"><text>"APPROVE"</text></outputEntry>
                  </rule>
                  <rule id="ruleManualReview">
                    <inputEntry id="inputEntrySalaryDefault"><text>-</text></inputEntry>
                    <inputEntry id="inputEntryRiskTierDefault"><text>-</text></inputEntry>
                    <outputEntry id="outputEntryNotApproved"><text>false</text></outputEntry>
                    <outputEntry id="outputEntryManualReview"><text>"MANUAL_REVIEW"</text></outputEntry>
                  </rule>
                </decisionTable>
              </decision>
            </definitions>
            """;

    public static final String BPMN_CONTENT = """
            {
              "nodes": [
                {"id": "start", "type": "startEvent", "label": "Start", "x": 80, "y": 162},
                {"id": "reviewApplication", "type": "userTask", "label": "Review application",
                 "assignee": "olivia", "formKey": "loanApplication", "slaKey": "loanApplicationSLA",
                 "x": 180, "y": 140},
                {"id": "reviewTimer", "type": "boundaryEvent", "label": "Review overdue (4h)",
                 "attachedTo": "reviewApplication", "timerDuration": "PT4H", "x": 227, "y": 202},
                {"id": "approvalGateway", "type": "exclusiveGateway", "label": "Approved?",
                 "x": 370, "y": 155},
                {"id": "lookupCustomer", "type": "serviceTask", "label": "Lookup customer",
                 "delegateExpression": "${serviceRegistryTask}",
                 "serviceKey": "customerService", "operationKey": "lookupCustomer",
                 "x": 490, "y": 140},
                {"id": "endApproved", "type": "endEvent", "label": "Approved", "x": 690, "y": 162},
                {"id": "endRejected", "type": "endEvent", "label": "Rejected", "x": 377, "y": 320},
                {"id": "endEscalated", "type": "endEvent", "label": "Escalated", "x": 227, "y": 340}
              ],
              "edges": [
                {"id": "flowStart", "source": "start", "target": "reviewApplication"},
                {"id": "flowReview", "source": "reviewApplication", "target": "approvalGateway"},
                {"id": "flowApprove", "source": "approvalGateway", "target": "lookupCustomer",
                 "condition": "${outcome == 'approve'}"},
                {"id": "flowReject", "source": "approvalGateway", "target": "endRejected"},
                {"id": "flowLookupEnd", "source": "lookupCustomer", "target": "endApproved"},
                {"id": "flowEscalate", "source": "reviewTimer", "target": "endEscalated"}
              ]
            }
            """;

    /**
     * Deployable/startable as-is: review user task (assignee olivia, form +
     * SLA references matching the form/sla modules) with an interrupting
     * boundary timer, approve/reject gateway, then the Service Registry
     * service task ({@code sr:service} is the extension the
     * {@code serviceRegistryTask} delegate reads).
     */
    public static final String BPMN_XML = """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                         xmlns:flowable="http://flowable.org/bpmn"
                         xmlns:form="http://example.com/form"
                         xmlns:sla="http://example.com/sla"
                         xmlns:sr="http://example.com/service-registry"
                         targetNamespace="http://example.com/spike">
              <process id="loanApproval" name="Loan Approval" isExecutable="true">
                <startEvent id="start" name="Start"/>
                <sequenceFlow id="flowStart" sourceRef="start" targetRef="reviewApplication"/>
                <userTask id="reviewApplication" name="Review application"
                          flowable:assignee="olivia" flowable:formKey="loanApplication">
                  <extensionElements>
                    <form:reference key="loanApplication"/>
                    <sla:reference key="loanApplicationSLA"/>
                  </extensionElements>
                </userTask>
                <boundaryEvent id="reviewTimer" name="Review overdue (4h)"
                               attachedToRef="reviewApplication" cancelActivity="true">
                  <timerEventDefinition>
                    <timeDuration>PT4H</timeDuration>
                  </timerEventDefinition>
                </boundaryEvent>
                <sequenceFlow id="flowEscalate" sourceRef="reviewTimer" targetRef="endEscalated"/>
                <sequenceFlow id="flowReview" sourceRef="reviewApplication" targetRef="approvalGateway"/>
                <exclusiveGateway id="approvalGateway" name="Approved?" default="flowReject"/>
                <sequenceFlow id="flowApprove" sourceRef="approvalGateway" targetRef="lookupCustomer">
                  <conditionExpression xsi:type="tFormalExpression">${outcome == 'approve'}</conditionExpression>
                </sequenceFlow>
                <sequenceFlow id="flowReject" sourceRef="approvalGateway" targetRef="endRejected"/>
                <serviceTask id="lookupCustomer" name="Lookup customer"
                             flowable:delegateExpression="${serviceRegistryTask}">
                  <extensionElements>
                    <sr:service key="customerService" operation="lookupCustomer"/>
                    <sr:inputMapping>[{"name":"customerId","variable":"customerId"}]</sr:inputMapping>
                    <sr:outputMapping>[{"path":"name","variable":"customerName","missing":"ignore","nullValue":"setToNull"},{"path":"risk.tier","variable":"riskTier","missing":"ignore","nullValue":"setToNull"}]</sr:outputMapping>
                  </extensionElements>
                </serviceTask>
                <sequenceFlow id="flowLookupEnd" sourceRef="lookupCustomer" targetRef="endApproved"/>
                <endEvent id="endApproved" name="Approved"/>
                <endEvent id="endRejected" name="Rejected"/>
                <endEvent id="endEscalated" name="Escalated"/>
              </process>
            </definitions>
            """;

    private ModelingSeedDefinitions() {
    }
}
