import React, {useEffect, useRef, useState} from 'react';
import {createRoot} from 'react-dom/client';
import BpmnModeler from 'bpmn-js/lib/Modeler';
import CmmnModeler from 'cmmn-js/lib/Modeler';
import DmnModeler from 'dmn-js/lib/Modeler';
import 'bpmn-js/dist/assets/diagram-js.css';
import 'bpmn-js/dist/assets/bpmn-font/css/bpmn.css';
import 'cmmn-js/dist/assets/diagram-js.css';
import 'cmmn-js/dist/assets/cmmn-font/css/cmmn.css';
import 'dmn-js/dist/assets/diagram-js.css';
import 'dmn-js/dist/assets/dmn-js-decision-table.css';
import 'dmn-js/dist/assets/dmn-js-decision-table-controls.css';
import 'dmn-js/dist/assets/dmn-js-drd.css';
import 'dmn-js/dist/assets/dmn-js-literal-expression.css';
import 'dmn-js/dist/assets/dmn-font/css/dmn.css';

const bpmnXml = `<?xml version="1.0" encoding="UTF-8"?>
<bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:bpmndi="http://www.omg.org/spec/BPMN/20100524/DI" xmlns:dc="http://www.omg.org/spec/DD/20100524/DC" xmlns:di="http://www.omg.org/spec/DD/20100524/DI" xmlns:flowable="http://flowable.org/bpmn" xmlns:sr="http://orchestrate.example/sr" id="Defs_1" targetNamespace="http://bpmn.io/schema/bpmn">
<bpmn:process id="loanProcess" isExecutable="true">
<bpmn:startEvent id="start"><bpmn:outgoing>f1</bpmn:outgoing></bpmn:startEvent>
<bpmn:userTask id="formTask" name="Loan details" flowable:assignee="\${initiator}"><bpmn:extensionElements><sr:reference formKey="loanApplication" slaKey="loanApplicationSLA"/></bpmn:extensionElements><bpmn:incoming>f1</bpmn:incoming><bpmn:outgoing>f2</bpmn:outgoing></bpmn:userTask>
<bpmn:serviceTask id="serviceTask" name="Customer service" flowable:delegateExpression="\${serviceRegistryTask}"><bpmn:incoming>f2</bpmn:incoming><bpmn:outgoing>f3</bpmn:outgoing></bpmn:serviceTask>
<bpmn:endEvent id="end"><bpmn:incoming>f3</bpmn:incoming></bpmn:endEvent>
<bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="formTask"/>
<bpmn:sequenceFlow id="f2" sourceRef="formTask" targetRef="serviceTask"/>
<bpmn:sequenceFlow id="f3" sourceRef="serviceTask" targetRef="end"/>
</bpmn:process>
<bpmndi:BPMNDiagram id="D1"><bpmndi:BPMNPlane id="P1" bpmnElement="loanProcess">
<bpmndi:BPMNShape id="s1" bpmnElement="start"><dc:Bounds x="160" y="120" width="36" height="36"/></bpmndi:BPMNShape>
<bpmndi:BPMNShape id="s2" bpmnElement="formTask"><dc:Bounds x="260" y="98" width="120" height="80"/></bpmndi:BPMNShape>
<bpmndi:BPMNShape id="s3" bpmnElement="serviceTask"><dc:Bounds x="460" y="98" width="120" height="80"/></bpmndi:BPMNShape>
<bpmndi:BPMNShape id="s4" bpmnElement="end"><dc:Bounds x="660" y="120" width="36" height="36"/></bpmndi:BPMNShape>
<bpmndi:BPMNEdge id="e1" bpmnElement="f1"><di:waypoint x="196" y="138"/><di:waypoint x="260" y="138"/></bpmndi:BPMNEdge>
<bpmndi:BPMNEdge id="e2" bpmnElement="f2"><di:waypoint x="380" y="138"/><di:waypoint x="460" y="138"/></bpmndi:BPMNEdge>
<bpmndi:BPMNEdge id="e3" bpmnElement="f3"><di:waypoint x="580" y="138"/><di:waypoint x="660" y="138"/></bpmndi:BPMNEdge>
</bpmndi:BPMNPlane></bpmndi:BPMNDiagram></bpmn:definitions>`;

const srModdle = {name:'SR',prefix:'sr',uri:'http://orchestrate.example/sr',xml:{tagAlias:'lowerCase'},associations:[],types:[{name:'Reference',superClass:['Element'],properties:[{name:'formKey',isAttr:true,type:'String'},{name:'slaKey',isAttr:true,type:'String'}]}]};

const cmmnXml = `<?xml version="1.0" encoding="UTF-8"?>
<cmmn:definitions xmlns:cmmn="http://www.omg.org/spec/CMMN/20151109/MODEL" xmlns:cmmndi="http://www.omg.org/spec/CMMN/20151109/DI" xmlns:dc="http://www.omg.org/spec/DD/20100524/DC" xmlns:di="http://www.omg.org/spec/DD/20100524/DI" id="Defs_1" targetNamespace="http://cmmn.io/schema/cmmn">
<cmmn:case id="loanCase"><cmmn:casePlanModel id="plan" name="Loan case">
<cmmn:planItem id="pi_stage" definitionRef="stage"/>
<cmmn:stage id="stage" name="Review">
<cmmn:planItem id="pi_task" definitionRef="humanTask"/>
<cmmn:planItem id="pi_event" definitionRef="eventListener"/>
<cmmn:humanTask id="humanTask" name="Review loan"/>
<cmmn:userEventListener id="eventListener" name="Cancel"/>
<cmmn:sentry id="entrySentry"><cmmn:planItemOnPart id="onPart" sourceRef="pi_task"><cmmn:standardEvent>complete</cmmn:standardEvent></cmmn:planItemOnPart></cmmn:sentry>
</cmmn:stage>
</cmmn:casePlanModel></cmmn:case>
<cmmndi:CMMNDiagram id="D1"><cmmndi:CMMNPlane id="P1" cmmnElementRef="plan">
<cmmndi:CMMNShape id="sh_plan" cmmnElementRef="plan"><dc:Bounds x="100" y="60" width="700" height="420"/></cmmndi:CMMNShape>
<cmmndi:CMMNShape id="sh_stage" cmmnElementRef="stage"><dc:Bounds x="180" y="130" width="420" height="260"/></cmmndi:CMMNShape>
<cmmndi:CMMNShape id="sh_task" cmmnElementRef="humanTask"><dc:Bounds x="230" y="200" width="120" height="80"/></cmmndi:CMMNShape>
<cmmndi:CMMNShape id="sh_event" cmmnElementRef="eventListener"><dc:Bounds x="430" y="200" width="100" height="80"/></cmmndi:CMMNShape>
</cmmndi:CMMNPlane></cmmndi:CMMNDiagram></cmmn:definitions>`;

const dmnXml = `<?xml version="1.0" encoding="UTF-8"?>
<definitions xmlns="https://www.omg.org/spec/DMN/20191111/MODEL/" xmlns:dmndi="https://www.omg.org/spec/DMN/20191111/DMNDI/" xmlns:dc="http://www.omg.org/spec/DD/20100524/DC" id="Defs_1" name="loan" namespace="http://camunda.org/schema/1.0/dmn">
<decision id="loanDecision" name="Loan decision"><decisionTable id="dt1" hitPolicy="FIRST">
<input id="in1" label="Salary"><inputExpression id="ie1" typeRef="integer"><text>salary</text></inputExpression></input>
<output id="out1" label="Approved" name="approved" typeRef="boolean"/>
<rule id="r1"><inputEntry id="re1"><text>&gt;= 1000</text></inputEntry><outputEntry id="oe1"><text>true</text></outputEntry></rule>
<rule id="r2"><inputEntry id="re2"><text>-</text></inputEntry><outputEntry id="oe2"><text>false</text></outputEntry></rule>
</decisionTable></decision>
<dmndi:DMNDI><dmndi:DMNDiagram id="DD1"><dmndi:DMNShape id="ds1" dmnElementRef="loanDecision"><dc:Bounds x="160" y="120" width="180" height="80"/></dmndi:DMNShape></dmndi:DMNDiagram></dmndi:DMNDI>
</definitions>`;

function Editor({kind}) {
  const ref = useRef(null); const modelerRef = useRef(null);
  const [out, setOut] = useState('');
  useEffect(() => {
    let m;
    if (kind === 'bpmn') { m = new BpmnModeler({container: ref.current, moddleExtensions: {sr: srModdle}}); m.importXML(bpmnXml); }
    if (kind === 'cmmn') { m = new CmmnModeler({container: ref.current}); m.importXML(cmmnXml); }
    if (kind === 'dmn') { m = new DmnModeler({container: ref.current}); m.importXML(dmnXml); }
    modelerRef.current = m;
    window.__modeler = m;
    return () => m.destroy();
  }, [kind]);
  const save = async () => { const {xml} = await modelerRef.current.saveXML({format:true}); setOut(xml); window.__savedXml = xml; };
  return <div>
    <button data-testid="save" onClick={save}>Export XML</button>
    <div ref={ref} style={{height:'560px',border:'1px solid #ccc',position:'relative'}} />
    <pre data-testid="xml" style={{maxHeight:200,overflow:'auto',fontSize:11}}>{out}</pre>
  </div>;
}

function App() {
  const [kind, setKind] = useState(new URLSearchParams(location.search).get('kind') || 'bpmn');
  return <div style={{fontFamily:'sans-serif'}}>
    <h3>Editor spike: {kind}</h3>
    {['bpmn','cmmn','dmn'].map(k => <button key={k} onClick={() => setKind(k)}>{k}</button>)}
    <Editor key={kind} kind={kind} />
  </div>;
}
createRoot(document.getElementById('root')).render(<App/>);
