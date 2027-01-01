# API typed-contract inventory (Robert L40, T5 2027-01-01)

Measured: 355 @RequestBody endpoints, 179 untyped (50.4%: JsonNode/Map/String bodies), 176 typed DTOs.

Done: typed DTOs reject unknown fields (spring.jackson.deserialization.fail-on-unknown-properties=true; lenient definition payloads opt out explicitly via @JsonIgnoreProperties). ci/api-typed-gate.py ratchets the untyped count (baseline in ci/api-typed-baseline.json, only shrinks).

Remaining: convert untyped endpoints module by module; each conversion lowers the baseline in the same diff. Untyped by module (largest first):

- form: 23
- hub: 18
- governance: 17
- design: 16
- inspect: 13
- identity: 11
- eventregistry: 10
- content: 9
- work: 9
- sla: 8
- schedule: 6
- dashboard: 5
- page: 5
- notification: 3
- query: 3
- search: 3
- businessapimodel: 3
- workspaceapp: 3
- action: 2
- dataobject: 2
- datasource: 2
- decisionservice: 2
- usermodel: 2
- datadictionary: 1
- history: 1
- serviceregistry: 1
- testmodel: 1
