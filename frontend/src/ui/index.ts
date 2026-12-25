// Cửa duy nhất của primitive chrome (design.md §4.2): màn hình chỉ
// import từ 'src/ui', import sâu 'src/ui/Btn' là vi phạm ratchet.
// ui.css KHÔNG import ở đây: chốt integrator F4 là main.tsx import
// './ui/ui.css' trước './styles.css' (một đường duy nhất, cascade
// xác định; test ui.test.tsx khóa thứ tự này).

export { Btn, type BtnProps, type BtnVariant } from './Btn';
export { IconBtn, type IconBtnProps } from './IconBtn';
export { Chip, type ChipProps } from './Chip';
export { Field, type FieldProps, type FieldLabelPosition } from './Field';
export {
  Heading, normalizeHeadingLevel,
  type HeadingProps, type HeadingLevel, type HeadingSize,
} from './Heading';
export { StatusText, type StatusTextProps, type StatusTone } from './StatusText';
export {
  TextField,
  type TextFieldProps,
  type TextFieldType,
} from './TextField';
export {
  SelectField,
  type SelectFieldProps,
  type SelectOption,
} from './SelectField';
export { TextAreaField, type TextAreaFieldProps } from './TextAreaField';
export { CheckboxField, type CheckboxFieldProps } from './CheckboxField';
export type { BtnSize, CanonicalAction, IconName } from './types';
