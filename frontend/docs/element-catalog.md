# Element catalog (generated)

Registry version: 1.0.0 · Elements: 100

Generated from `frontend/src/element-registry` — do not edit by hand.

## text — Text / Văn bản

- kind: field · category: input · valueType: string · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Text element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| placeholder | localized-text |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## textarea — Textarea / Văn bản dài

- kind: field · category: input · valueType: string · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Textarea element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| placeholder | localized-text |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## number — Number / Số

- kind: field · category: input · valueType: number · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Number element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| min | number |  |  |  |  |
| max | number |  |  |  |  |
| step | number |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## date — Date / Ngày

- kind: field · category: input · valueType: date · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Date element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| placeholder | localized-text |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## select — Select / Chọn một

- kind: field · category: choice · valueType: string · binding: variable · scope: both · version: 1.0.0
- items: option in `options` (label, value, disabled)
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Select element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| options | options |  |  |  |  |
| datasource | binding |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## radio — Radio / Nút chọn

- kind: field · category: choice · valueType: string · binding: variable · scope: both · version: 1.0.0
- items: option in `options` (label, value, disabled)
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Radio element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| options | options |  |  |  |  |
| datasource | binding |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## checkbox — Checkbox / Ô chọn

- kind: field · category: choice · valueType: boolean · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Checkbox element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## switch — Switch / Công tắc

- kind: field · category: choice · valueType: boolean · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Switch element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## file — File / Tệp đính kèm

- kind: field · category: input · valueType: file · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The File element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| accept | text |  |  |  |  |
| maxSize | number |  |  |  |  |
| multiple | switch |  | false |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## userPicker — User picker / Chọn người/nhóm

- kind: field · category: input · valueType: string · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The User picker element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| pickerKind | select | user \| group \| userGroup | "userGroup" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## subform — Subform / repeat / Biểu mẫu phụ / lặp

- kind: container · category: container · valueType: object[] · binding: variable · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, disabled, vi, en, keyboard
- a11y keyboard: yes — The Subform / repeat element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| repeat | switch |  | false |  |  |
| components | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## richText — Rich text / Văn bản giàu

- kind: field · category: input · valueType: string · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Rich text element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## queryBuilder — Query builder / Điều kiện lọc

- kind: field · category: data · valueType: object · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Query builder element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## signature — Signature / Chữ ký

- kind: field · category: input · valueType: string · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Signature element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## slider — Slider / Thanh trượt

- kind: field · category: input · valueType: number · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Slider element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| min | number |  |  |  |  |
| max | number |  |  |  |  |
| step | number |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## password — Password / Mật khẩu

- kind: field · category: input · valueType: string · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Password element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| placeholder | localized-text |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## checkboxGroup — Checkbox group / Nhóm ô chọn

- kind: field · category: choice · valueType: string[] · binding: variable · scope: both · version: 1.0.0
- items: option in `options` (label, value, disabled)
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Checkbox group element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| options | options |  |  |  |  |
| datasource | binding |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## multiSelect — Multi-select / Chọn nhiều

- kind: field · category: choice · valueType: string[] · binding: variable · scope: both · version: 1.0.0
- items: option in `options` (label, value, disabled)
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Multi-select element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| options | options |  |  |  |  |
| datasource | binding |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## groupOfPeople — Group of people / Nhóm người

- kind: field · category: input · valueType: string[] · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Group of people element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## panel — Panel / Khung nhóm

- kind: container · category: container · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, disabled, vi, en, keyboard
- a11y keyboard: yes — The Panel element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| components | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## tabs — Tabs / Thẻ

- kind: container · category: container · valueType: none · binding: display-only · scope: both · version: 1.0.0
- items: tab in `tabs` (label, key, disabled, badgeText)
- events: change
- states: empty, one, many, ugly-data, disabled, vi, en, keyboard
- a11y keyboard: yes — The Tabs element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| tabConfig | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## wizard — Wizard / Các bước

- kind: container · category: container · valueType: none · binding: display-only · scope: both · version: 1.0.0
- items: step in `steps` (label, description, disabled)
- events: change
- states: empty, one, many, ugly-data, disabled, vi, en, keyboard
- a11y keyboard: yes — The Wizard element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| steps | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## accordion — Accordion / Gập/mở

- kind: container · category: container · valueType: none · binding: display-only · scope: both · version: 1.0.0
- items: section in `sections` (label, disabled)
- events: change
- states: empty, one, many, ugly-data, disabled, vi, en, keyboard
- a11y keyboard: yes — The Accordion element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| sections | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## modal — Modal / Hộp thoại

- kind: container · category: container · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, disabled, vi, en, keyboard
- a11y keyboard: yes — The Modal element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| triggerLabel | localized-text |  |  |  |  |
| components | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## alert — Alert / Cảnh báo

- kind: display · category: display · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Alert element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| text | localized-text |  |  |  |  |
| level | select | info \| success \| warning \| danger | "info" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## actionButton — Action button / Nút hành động

- kind: action · category: action · valueType: none · binding: display-only · scope: both · version: 1.0.0
- events: click
- states: one, disabled, no-permission, vi, en, keyboard
- a11y keyboard: yes — The Action button element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| action | json |  |  |  |  |
| prominence | select | primary \| secondary \| tertiary \| danger |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## chart — Chart / Biểu đồ

- kind: display · category: display · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Chart element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| chartType | select | bar \| line \| pie | "bar" |  |  |
| data | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## validationPanel — Validation panel / Panel lỗi kiểm tra

- kind: display · category: display · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Validation panel element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## taskList — Task list / Danh sách việc

- kind: display · category: data · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Task list element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## processList — Process list / Danh sách quy trình

- kind: display · category: data · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Process list element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## caseList — Case list / Danh sách hồ sơ

- kind: display · category: data · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Case list element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## queryTable — Query table / Bảng truy vấn

- kind: display · category: data · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Query table element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| columns | json |  |  |  |  |
| query | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## masterDetail — Master-detail / Danh sách – chi tiết

- kind: container · category: container · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, disabled, vi, en, keyboard
- a11y keyboard: yes — The Master-detail element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| masterDetail | json |  |  |  |  |
| detailComponents | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## gridData — Server data grid / Bảng dữ liệu máy chủ

- kind: field · category: data · valueType: string · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Server data grid element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| gridData | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## propertyGrid — Property grid / Lưới thuộc tính

- kind: field · category: data · valueType: object · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Property grid element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| propertyGrid | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## splitter — Splitter / Chia hai khung

- kind: container · category: container · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, disabled, vi, en, keyboard
- a11y keyboard: yes — The Splitter element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| splitter | json |  |  |  |  |
| sections | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## documentGallery — Document gallery / Thư viện tài liệu

- kind: display · category: data · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Document gallery element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| documentGallery | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## pdfViewer — PDF viewer / Xem PDF

- kind: display · category: data · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The PDF viewer element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## textDisplay — Text display / Hiển thị chữ

- kind: display · category: display · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Text display element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## textList — Text list / Danh sách chữ

- kind: display · category: display · valueType: none · binding: display-only · scope: both · version: 1.0.0
- items: textItem in `items` (text)
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Text list element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| items | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## blankSpace — Blank space / Khoảng trống

- kind: display · category: display · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Blank space element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## iframe — Iframe / Nhúng trang

- kind: display · category: display · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Iframe element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## image — Image / Ảnh

- kind: display · category: display · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Image element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| src | text |  |  |  |  |
| imageFit | select | cover \| contain | "cover" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## badge — Badge / Nhãn trạng thái

- kind: display · category: display · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Badge element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| text | localized-text |  |  |  |  |
| level | select | info \| success \| warning \| danger | "info" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## progress — Progress / Tiến độ

- kind: display · category: display · valueType: number · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Progress element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| value | number |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## heading — Heading / Tiêu đề

- kind: display · category: display · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Heading element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| headingLevel | select | 1 \| 2 \| 3 \| 4 \| 5 \| 6 | 2 |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## label — Label / Nhãn / đoạn chữ

- kind: display · category: display · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Label element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## divider — Divider / Đường kẻ

- kind: display · category: display · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Divider element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## person — Person / Người

- kind: field · category: input · valueType: string · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Person element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## dataObjectSelect — Data object select / Chọn đối tượng dữ liệu

- kind: field · category: choice · valueType: string · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Data object select element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## serviceModelSelect — Service model select / Chọn dịch vụ

- kind: field · category: choice · valueType: string · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Service model select element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## button — Button / Nút

- kind: action · category: action · valueType: none · binding: display-only · scope: both · version: 1.0.0
- events: click
- states: one, disabled, no-permission, vi, en, keyboard
- a11y keyboard: yes — The Button element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| variant | select | primary \| default \| danger \| dashed \| link \| text | "default" |  |  |
| prominence | select | primary \| secondary \| tertiary \| danger |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## link — Link / Liên kết

- kind: action · category: action · valueType: none · binding: display-only · scope: both · version: 1.0.0
- events: click
- states: one, disabled, no-permission, vi, en, keyboard
- a11y keyboard: yes — The Link element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| href | text |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## list — List / Danh sách

- kind: display · category: display · valueType: none · binding: display-only · scope: both · version: 1.0.0
- items: textItem in `items` (text)
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The List element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| items | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## createInstanceButton — Create instance button / Nút tạo hồ sơ

- kind: action · category: action · valueType: none · binding: display-only · scope: both · version: 1.0.0
- events: click
- states: one, disabled, no-permission, vi, en, keyboard
- a11y keyboard: yes — The Create instance button element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## userEventListenerButton — User event listener button / Nút sự kiện

- kind: action · category: action · valueType: none · binding: display-only · scope: form · version: 1.0.0
- events: click
- states: one, disabled, no-permission, vi, en, keyboard
- a11y keyboard: yes — The User event listener button element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## expressionButton — Expression button / Nút biểu thức

- kind: action · category: action · valueType: none · binding: display-only · scope: both · version: 1.0.0
- events: click
- states: one, disabled, no-permission, vi, en, keyboard
- a11y keyboard: yes — The Expression button element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## serviceButton — Service button / Nút gọi dịch vụ

- kind: action · category: action · valueType: none · binding: display-only · scope: both · version: 1.0.0
- events: click
- states: one, disabled, no-permission, vi, en, keyboard
- a11y keyboard: yes — The Service button element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## dataObjectTable — Data object table / Bảng đối tượng dữ liệu

- kind: display · category: data · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Data object table element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## serviceModelTable — Service model table / Bảng dịch vụ

- kind: display · category: data · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Service model table element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## attachmentList — Attachment list / Danh sách đính kèm

- kind: display · category: data · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Attachment list element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## imageGallery — Image gallery / Thư viện ảnh

- kind: display · category: data · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Image gallery element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## datatable — Data table / Bảng dữ liệu

- kind: display · category: data · valueType: none · binding: display-only · scope: page · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Data table element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| columns | json |  |  |  |  |
| pageSize | number |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## kpi — KPI / KPI

- kind: display · category: data · valueType: number · binding: display-only · scope: page · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The KPI element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## scopeDetail — Scope detail / Chi tiết hồ sơ

- kind: display · category: data · valueType: none · binding: display-only · scope: page · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Scope detail element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## work-action — Work action / Thao tác Work

- kind: action · category: action · valueType: none · binding: display-only · scope: both · version: 1.0.0
- events: click
- states: one, disabled, no-permission, vi, en, keyboard
- a11y keyboard: yes — The Work action element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| action | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## record — Record / Bản ghi

- kind: display · category: data · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Record element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| recordBinding | binding |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## lookup — Lookup / Tra cứu

- kind: field · category: choice · valueType: string · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Lookup element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| lookup | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## tagbox — Tag box / Thẻ chọn

- kind: field · category: choice · valueType: string[] · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Tag box element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| options | options |  |  |  |  |
| tagbox | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## treeSelect — Tree select / Chọn cây

- kind: field · category: choice · valueType: object · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Tree select element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| treeSelect | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## masked — Masked input / Nhập theo mẫu

- kind: field · category: input · valueType: string · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Masked input element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| masked | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## currency — Currency / Tiền tệ

- kind: field · category: input · valueType: string · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Currency element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| currency | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## dateRange — Date range / Khoảng ngày

- kind: field · category: input · valueType: date-range · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Date range element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| dateRange | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## kanban — Kanban board / Bảng giai đoạn

- kind: display · category: data · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Kanban board element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| kanban | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## calendar — Calendar / Lịch

- kind: display · category: data · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Calendar element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| calendar | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## savedView — Saved view / Góc nhìn đã lưu

- kind: field · category: data · valueType: object · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Saved view element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| savedView | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## activityTimeline — Activity timeline / Dòng hoạt động

- kind: display · category: data · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Activity timeline element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| activityTimeline | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## approvalChecklist — Approval checklist / Phê duyệt kiểm tra

- kind: field · category: data · valueType: object · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Approval checklist element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| approvalChecklist | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## importWizard — Import wizard / Nhập dữ liệu

- kind: field · category: data · valueType: object · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Import wizard element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| importWizard | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## auditDiff — Audit diff / Đối chiếu thay đổi

- kind: display · category: data · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Audit diff element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| auditDiff | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## notificationCenter — Notification center / Thông báo

- kind: display · category: data · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Notification center element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| notificationCenter | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## cardList — Card list / Danh sách thẻ

- kind: field · category: display · valueType: string · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Card list element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| cardList | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## smartInput — Smart input / Nhập thông minh

- kind: field · category: input · valueType: string · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Smart input element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| smartInput | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## barcode — QR / barcode / Mã QR / mã vạch

- kind: field · category: input · valueType: string · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The QR / barcode element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| barcode | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## mapPicker — Map picker / Chọn vị trí

- kind: field · category: input · valueType: object · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Map picker element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| mapPicker | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## unitDuration — Unit / duration / Đơn vị / thời lượng

- kind: field · category: input · valueType: object · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Unit / duration element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| unitDuration | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## codeEditor — Code editor / Soạn công thức / mã

- kind: field · category: input · valueType: string · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Code editor element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| codeEditor | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## miniChart — Mini chart / Biểu đồ nhỏ

- kind: display · category: display · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Mini chart element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| miniChart | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## orgChart — Org chart / Sơ đồ tổ chức

- kind: display · category: display · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Org chart element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| orgChart | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## chatThread — Chat thread / Trao đổi

- kind: field · category: input · valueType: object[] · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Chat thread element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| chatThread | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## a11yToolbar — Accessibility toolbar / Thanh trợ năng

- kind: display · category: display · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Accessibility toolbar element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| a11yToolbar | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## navigationBar — Navigation / filters / Điều hướng / lọc

- kind: layout · category: data · valueType: object · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, one, many, ugly-data, disabled, vi, en, keyboard
- a11y keyboard: yes — The Navigation / filters element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| navigationBar | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## recordSummary — Record summary / Tóm tắt bản ghi

- kind: display · category: display · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Record summary element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| recordSummary | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## mediaViewer — Media viewer / Xem phương tiện

- kind: field · category: data · valueType: object · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Media viewer element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| mediaViewer | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## operationsPanel — Operations / approval / Vận hành / duyệt

- kind: field · category: data · valueType: object · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Operations / approval element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| operationsPanel | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## ledgerHistory — Ledger history / Lịch sử sổ cái

- kind: display · category: data · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: yes — Ledger history element must have a screen-reader readable label and state.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| ledgerHistory | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## commandBar — Command bar / Thanh lệnh

- kind: layout · category: action · valueType: none · binding: display-only · scope: both · version: 1.0.0
- events: change
- states: empty, one, many, ugly-data, disabled, vi, en, keyboard
- a11y keyboard: yes — The Command bar element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| commandBar | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## sidePanel — Side panel / Panel bên

- kind: container · category: container · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, disabled, vi, en, keyboard
- a11y keyboard: yes — The Side panel element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| sidePanel | json |  |  |  |  |
| components | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## allocationPanel — Allocation / reservation / Phân bổ / giữ chỗ

- kind: display · category: data · valueType: none · binding: display-only · scope: both · version: 1.0.0
- states: empty, one, many, ugly-data, vi, en
- a11y keyboard: no — The Allocation / reservation element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| allocationPanel | json |  |  |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

## hidden — Hidden / Ẩn

- kind: field · category: input · valueType: string · binding: variable · scope: both · version: 1.0.0
- events: change
- states: empty, filled, readonly, disabled, error, vi, en, keyboard
- a11y keyboard: yes — The Hidden element must expose its label and state to screen readers.

| prop | control | enum | default | required | deprecated |
|---|---|---|---|---|---|
| label | localized-text |  |  | yes |  |
| description | localized-text |  |  |  |  |
| tooltip | localized-text |  |  |  |  |
| accessibilityText | localized-text |  |  |  |  |
| labelPosition | select | top \| left \| hidden | "top" |  |  |
| required | switch |  | false |  |  |
| disabled | switch |  | false |  |  |
| visibleWhen | condition |  |  |  |  |
| tone | select | standard \| accent \| positive \| negative \| warning \| secondary | "standard" |  |  |
| marginBelow | select | none \| small \| standard \| large | "standard" |  |  |
| style.background | color-token |  |  |  | since 1.0.0, use tone |
| style.borderColor | color-token |  |  |  | since 1.0.0, use tone |
| style.textColor | color-token |  |  |  | since 1.0.0, use tone |

