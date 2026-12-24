/**
 * Data object definitions and instances, reference links and the BPMN/CMMN task engine binding, behind dataobject.api.
 *
 * <p>Not responsible for: Dictionary type system (datadictionary), reference data (masterdata), file storage (content).
 *
 * <p>Tier: platform (index group: Dữ liệu, nội dung & truy vấn). Consumes audit, datadictionary, security, serviceregistry, recordmodel and recordstore through their api packages. GĐ1 lát E: adapter dual-read/không dual-write sang record core, công cụ chuyển đổi và telemetry API cũ nằm trong module này; cạnh dataobject → recordmodel/recordstore cần integrator cập nhật modules/README + ratchet baseline.
 */
package com.example.spike.dataobject;
