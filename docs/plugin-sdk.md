# Plugin SDK — Page/Form (R51 prototype, chờ backend Olivia)

Trạng thái: frontend prototype mock. Catalog/code hiện nằm ở
`frontend/src/formspike/plugins.ts`; backend lưu trữ/duyệt/ký/rollback
chờ phía Olivia khớp contract dưới đây. Không dùng cho production
trước khi backend duyệt xong.

## Khi nào dùng plugin

- Ưu tiên control gốc + properties, rồi Custom block declarative
  (nhóm element, không code).
- Plugin code chỉ khi UI thật sự chưa có (ví dụ thẻ hồ sơ tương tác
  riêng). User/AI đóng gói theo template này.

## Manifest

```json
{
  "id": "record-summary",
  "version": 1,
  "name": { "vi": "Hồ sơ tóm tắt", "en": "Record summary" },
  "description": { "vi": "...", "en": "..." },
  "category": "mine | workspace | prebuilt",
  "propsSchema": [
    { "key": "title", "label": { "vi": "Tiêu đề", "en": "Title" },
      "type": "text | number | boolean | select",
      "default": "Hồ sơ tóm tắt",
      "options": [{ "value": "a", "label": { "vi": "A", "en": "A" } }] }
  ],
  "events": [{ "type": "approve", "label": { "vi": "Khi duyệt", "en": "On approve" } }],
  "dataPermissions": ["record.summary"],
  "sampleData": { "record": { "code": "HS-001" } },
  "thumbnail": null,
  "code": "/* JS dùng window.PluginSDK */"
}
```

- `id`: slug chữ thường/gạch nối. `version`: nguyên >= 1, tăng mỗi
  lần sửa; definition pin `{pluginId, version, props}` và chỉ nâng
  version khi user bấm tường minh.
- `propsSchema` sinh inspector tự động (text/number/switch/select).
- `sampleData` để preview đúng trên canvas khi kéo thả.
- Validate phía frontend: `validatePluginManifest` (id/version/
  props trùng key/select thiếu options/quyền sai dạng/code rỗng
  hoặc > 200k ký tự đều báo lỗi rõ).

## Vòng đời model/event

Plugin chạy trong iframe `sandbox="allow-scripts"` (không
`allow-same-origin`), `srcdoc`, giao tiếp `postMessage`:

- Host → plugin: `{source:'flowable-host', type:'plugin:model',
  model:{props, data}}`. `data` chỉ gồm khóa thuộc
  `dataPermissions` đã khai báo.
- Plugin dùng SDK host cấp:
  - `PluginSDK.onModel(cb)` — nhận model mỗi khi props/data đổi.
  - `PluginSDK.emit(type, payload)` — phát event đã khai trong
    manifest; host quyết định action (gán biến, phát sự kiện trang,
    gọi service theo cấu hình Sự kiện).
  - `PluginSDK.ready()` — báo sẵn sàng; quá 2,5s không ready hoặc
    code throw thì host hiện trạng thái lỗi trong khung, designer
    không vỡ.
- Host chỉ nhận message khi `event.source` đúng iframe của plugin
  đó, kèm tag `source:'flowable-plugin'`.

## Giới hạn quyền

- Plugin không chạm DOM host, không có token/cookie host, không gọi
  API tuỳ ý. Muốn dữ liệu: khai `dataPermissions`, host cấp qua
  model; muốn hành động: phát event, host thực thi.
- Không `eval` code từ nguồn chưa duyệt ở host; code chỉ chạy
  trong sandbox.

## Contract backend đề xuất (Olivia)

- `GET /api/plugins?category=mine|workspace|prebuilt`
- `GET /api/plugins/{id}/versions/{version}` — manifest + code
- `POST /api/plugins` — gửi duyệt (manifest + code + hash)
- `POST /api/plugins/{id}/approve` — duyệt/ký hash, phát hành version
- `POST /api/plugins/{id}/rollback {version}`
- Checklist duyệt: validate manifest, quét code (không fetch tuỳ ý,
  không truy cập storage), kiểm quyền dữ liệu tối thiểu, sampleData
  không chứa dữ liệu thật, thumbnail, version pin/rollback test.

## Template tối thiểu

```js
var root = document.getElementById('root');
PluginSDK.onModel(function (model) {
  var p = model.props || {};
  root.innerHTML = '<strong>' + (p.title || '') + '</strong>'
    + '<button id="go">Chạy</button>';
  document.getElementById('go').addEventListener('click', function () {
    PluginSDK.emit('approve', { variable: 'pluginStatus', value: 'approved' });
  });
});
PluginSDK.ready();
```
