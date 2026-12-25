/**
 * Registry nguồn dữ liệu và query contract dùng chung Grid/Page/Report/Form: descriptor trường/capability, filter/sort/page/aggregate, permission/masking phía server.
 *
 * <p>Not responsible for: Lưu trữ/truy vấn từng nguồn do module sở hữu (recordstore, work, identity, org, content, audit, dataobject, datadictionary, serviceregistry); query definition đã lưu (query); renderer báo cáo (report).
 *
 * <p>Tier: platform (index group: Dữ liệu, nội dung & truy vấn). Adjacent modules are
 * reached through their {@code api} package only; this module's own
 * contract for other modules lives in {@code datasource.api}.
 */
package com.example.spike.datasource;
