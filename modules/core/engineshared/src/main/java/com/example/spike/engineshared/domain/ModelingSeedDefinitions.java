package com.example.spike.engineshared.domain;

/**
 * Seed definitions for the default tenant: the {@code loanDecision} DMN loan
 * decision table, the {@code loanApproval} BPMN process and the
 * {@code loanCase} CMMN case, plus the Design-seeded
 * {@code customerOnboarding} BPMN / {@code customerCase} CMMN /
 * {@code riskDecision} DMN models whose XML lives in classpath resources
 * (the same documents the Design registry references). Content is the
 * editor shape (DMN table / BPMN graph / CMMN plan-item graph) mirroring
 * that XML; XML is the matching engine document and must
 * deploy/evaluate/start on Flowable OSS as-is.
 */
public final class ModelingSeedDefinitions {

    public static final String DMN_KEY = "loanDecision";
    public static final String DMN_NAME = "Loan Decision";
    public static final String BPMN_KEY = "loanApproval";
    public static final String BPMN_NAME = "Loan Approval";
    public static final String CMMN_KEY = "loanCase";
    public static final String CMMN_NAME = "Loan Case";

    // Design-seeded models: XML is read from the classpath resource at seed
    // time (single source with the Design registry / engine samples), the
    // content constants below mirror that XML in editor shape.
    public static final String CUSTOMER_BPMN_KEY = "customerOnboarding";
    public static final String CUSTOMER_BPMN_NAME = "Customer Onboarding";
    public static final String CUSTOMER_BPMN_XML_RESOURCE =
            "processes/customer-onboarding.bpmn20.xml";
    public static final String CUSTOMER_CMMN_KEY = "customerCase";
    public static final String CUSTOMER_CMMN_NAME = "Customer Case";
    public static final String CUSTOMER_CMMN_XML_RESOURCE = "cmmn/customer-case.cmmn";
    public static final String RISK_DMN_KEY = "riskDecision";
    public static final String RISK_DMN_NAME = "Risk Decision";
    public static final String RISK_DMN_XML_RESOURCE = "decisions/risk-decision.dmn.xml";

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

    public static final String CMMN_CONTENT = """
            {
              "nodes": [
                {"id": "reviewStage", "type": "stage", "label": "Review",
                 "x": 120, "y": 80, "w": 640, "h": 540, "props": {}},
                {"id": "approveLoan", "type": "userEventListener", "label": "Approve loan",
                 "x": 180, "y": 180, "props": {"parentId": "reviewStage"}},
                {"id": "reviewLoan", "type": "humanTask", "label": "Review loan",
                 "x": 360, "y": 160,
                 "props": {"parentId": "reviewStage", "assignee": "olivia",
                           "formKey": "loanApplication", "slaKey": "loanApplicationSLA"}},
                {"id": "reviewTimer", "type": "timerEvent", "label": "Review overdue (4h)",
                 "x": 360, "y": 300,
                 "props": {"parentId": "reviewStage", "timerDuration": "PT4H"}},
                {"id": "reviewComplete", "type": "milestone", "label": "Review complete",
                 "x": 580, "y": 180, "props": {"parentId": "reviewStage"}},
                {"id": "additionalChecks", "type": "planFragment", "label": "Additional checks",
                 "x": 160, "y": 440, "w": 300, "h": 140,
                 "props": {"parentId": "reviewStage", "discretionary": true}},
                {"id": "requestDocuments", "type": "humanTask", "label": "Request documents",
                 "x": 220, "y": 480,
                 "props": {"parentId": "additionalChecks", "discretionary": true,
                           "assignee": "olivia"}},
                {"id": "cancelReview", "type": "userEventListener", "label": "Cancel review",
                 "x": 860, "y": 180, "props": {}}
              ],
              "edges": [
                {"id": "edgeApproveReview", "source": "approveLoan",
                 "target": "reviewLoan", "kind": "entry"},
                {"id": "edgeReviewMilestone", "source": "reviewLoan",
                 "target": "reviewComplete", "kind": "entry"},
                {"id": "edgeCancelStage", "source": "cancelReview",
                 "target": "reviewStage", "kind": "exit"}
              ],
              "sentries": [
                {"id": "sentryReviewLoan", "kind": "entry", "targetId": "reviewLoan",
                 "sourceId": "approveLoan", "standardEvent": "occur"},
                {"id": "sentryReviewComplete", "kind": "entry",
                 "targetId": "reviewComplete", "sourceId": "reviewLoan",
                 "standardEvent": "complete"},
                {"id": "sentryExitReview", "kind": "exit", "targetId": "reviewStage",
                 "sourceId": "cancelReview", "standardEvent": "occur"}
              ]
            }
            """;

    /**
     * Deployable/startable as-is: a review stage whose human task (assignee
     * olivia, form + SLA references matching the form/sla modules) waits
     * behind the approve-loan user event listener entry sentry, a 4h timer
     * listener, a review-complete milestone, a discretionary plan fragment
     * (request-documents human task, planned on demand from the stage
     * planning table) and a cancel-review user event listener wired to the
     * stage exit sentry. Plan item ids are {@code planItem<NodeId>};
     * definitions carry the editor node ids.
     */
    public static final String CMMN_XML = """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                         xmlns:flowable="http://flowable.org/cmmn"
                         xmlns:form="http://example.com/form"
                         xmlns:sla="http://example.com/sla"
                         targetNamespace="http://example.com/spike">
              <case id="loanCase" name="Loan Case">
                <casePlanModel id="loanCasePlan" name="Loan case plan">
                  <planItem id="planItemReviewStage" definitionRef="reviewStage">
                    <exitCriterion id="exitReviewStage" sentryRef="sentryExitReview"/>
                  </planItem>
                  <planItem id="planItemCancelReview" definitionRef="cancelReview"/>
                  <sentry id="sentryExitReview">
                    <planItemOnPart id="onPartCancelReview" sourceRef="planItemCancelReview">
                      <standardEvent>occur</standardEvent>
                    </planItemOnPart>
                  </sentry>
                  <stage id="reviewStage" name="Review">
                    <planItem id="planItemApproveLoan" definitionRef="approveLoan"/>
                    <planItem id="planItemReviewLoan" definitionRef="reviewLoan">
                      <entryCriterion id="entryReviewLoan" sentryRef="sentryReviewLoan"/>
                    </planItem>
                    <planItem id="planItemReviewTimer" definitionRef="reviewTimer"/>
                    <planItem id="planItemReviewComplete" definitionRef="reviewComplete">
                      <entryCriterion id="entryReviewComplete"
                                      sentryRef="sentryReviewComplete"/>
                    </planItem>
                    <sentry id="sentryReviewLoan">
                      <planItemOnPart id="onPartApproveLoan" sourceRef="planItemApproveLoan">
                        <standardEvent>occur</standardEvent>
                      </planItemOnPart>
                    </sentry>
                    <sentry id="sentryReviewComplete">
                      <planItemOnPart id="onPartReviewLoan" sourceRef="planItemReviewLoan">
                        <standardEvent>complete</standardEvent>
                      </planItemOnPart>
                    </sentry>
                    <planningTable id="reviewPlanningTable">
                      <discretionaryItem id="discretionaryAdditionalChecks"
                                         definitionRef="additionalChecks"/>
                    </planningTable>
                    <userEventListener id="approveLoan" name="Approve loan"/>
                    <humanTask id="reviewLoan" name="Review loan"
                               flowable:assignee="olivia"
                               flowable:formKey="loanApplication">
                      <extensionElements>
                        <form:reference key="loanApplication"/>
                        <sla:reference key="loanApplicationSLA"/>
                      </extensionElements>
                    </humanTask>
                    <timerEventListener id="reviewTimer" name="Review overdue (4h)">
                      <timerExpression>PT4H</timerExpression>
                    </timerEventListener>
                    <milestone id="reviewComplete" name="Review complete"/>
                    <planFragment id="additionalChecks" name="Additional checks">
                      <planItem id="planItemRequestDocuments"
                                definitionRef="requestDocuments"/>
                    </planFragment>
                    <humanTask id="requestDocuments" name="Request documents"
                               flowable:assignee="olivia"/>
                  </stage>
                  <userEventListener id="cancelReview" name="Cancel review"/>
                </casePlanModel>
              </case>
            </definitions>
            """;

    /** Editor graph mirroring {@code processes/customer-onboarding.bpmn20.xml}. */
    public static final String CUSTOMER_BPMN_CONTENT = """
            {
              "nodes": [
                {"id": "start", "type": "startEvent", "label": "Start", "x": 80, "y": 162, "props": {}},
                {"id": "lookupCustomer", "type": "serviceTask",
                 "label": "Lookup customer (Service Registry)", "x": 220, "y": 140,
                 "props": {"serviceKey": "customerService", "operationKey": "lookupCustomer",
                           "mappingIn": "customerId=customerId",
                           "mappingOut": "name=customerName; risk.tier=riskTier; risk.score=riskScore; nickname=nickname"}},
                {"id": "customerNotFoundBoundary", "type": "boundaryError",
                 "label": "Customer not found", "x": 267, "y": 202,
                 "props": {"hostId": "lookupCustomer", "errorCode": "CUSTOMER_NOT_FOUND"}},
                {"id": "fixCustomerData", "type": "userTask", "label": "Fix customer data",
                 "x": 220, "y": 300, "props": {}},
                {"id": "riskGateway", "type": "exclusiveGateway", "label": "Risk tier?",
                 "x": 460, "y": 155, "props": {}},
                {"id": "manualReview", "type": "userTask", "label": "Manual review",
                 "x": 580, "y": 140, "props": {}},
                {"id": "endApproved", "type": "endEvent", "label": "Approved",
                 "x": 760, "y": 162, "props": {}},
                {"id": "endRejected", "type": "endEvent", "label": "Rejected",
                 "x": 420, "y": 320, "props": {}}
              ],
              "edges": [
                {"id": "flow1", "source": "start", "target": "lookupCustomer"},
                {"id": "flowNotFound", "source": "customerNotFoundBoundary",
                 "target": "fixCustomerData"},
                {"id": "flowFixEnd", "source": "fixCustomerData", "target": "endRejected"},
                {"id": "flow2", "source": "lookupCustomer", "target": "riskGateway"},
                {"id": "flowManual", "source": "riskGateway", "target": "manualReview",
                 "condition": "${riskTier == 'HIGH'}"},
                {"id": "flowAuto", "source": "riskGateway", "target": "endApproved"},
                {"id": "flowManualEnd", "source": "manualReview", "target": "endApproved"}
              ]
            }
            """;

    /** Editor graph mirroring {@code cmmn/customer-case.cmmn}. */
    public static final String CUSTOMER_CMMN_CONTENT = """
            {
              "nodes": [
                {"id": "lookupCustomerTask", "type": "serviceTask",
                 "label": "Lookup customer (Service Registry)", "x": 160, "y": 160,
                 "props": {"serviceKey": "customerService", "operationKey": "lookupCustomer",
                           "mappingIn": "customerId=customerId",
                           "mappingOut": "name=customerName; risk.tier=riskTier"}},
                {"id": "reviewTask", "type": "humanTask", "label": "Review customer",
                 "x": 420, "y": 160, "props": {}}
              ],
              "edges": [
                {"id": "edgeLookupReview", "source": "lookupCustomerTask",
                 "target": "reviewTask", "kind": "entry", "standardEvent": "complete"}
              ],
              "sentries": [
                {"id": "sentryReview", "kind": "entry", "targetId": "reviewTask",
                 "sourceId": "lookupCustomerTask", "standardEvent": "complete"}
              ]
            }
            """;

    /** Editor table mirroring {@code decisions/risk-decision.dmn.xml}. */
    public static final String RISK_DMN_CONTENT = """
            {
              "hitPolicy": "FIRST",
              "inputs": [
                {"id": "inputRiskTier", "label": "Risk Tier", "expression": "riskTier", "typeRef": "string"}
              ],
              "outputs": [
                {"id": "outputDecision", "label": "Decision", "name": "decision", "typeRef": "string"}
              ],
              "rules": [
                {"id": "ruleHigh",
                 "inputEntries": ["\\"HIGH\\""],
                 "outputEntries": ["\\"MANUAL_REVIEW\\""]},
                {"id": "ruleDefault",
                 "inputEntries": ["-"],
                 "outputEntries": ["\\"AUTO_APPROVE\\""]}
              ]
            }
            """;

    private ModelingSeedDefinitions() {
    }
}
