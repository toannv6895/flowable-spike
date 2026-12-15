// Renderer chọn lọc thay cho import 'amis' đầy đủ / amis minimal
// (minimal đăng ký lazy mọi renderer nên bundler vẫn xử lý toàn bộ,
// build OOM ở heap mặc định). Chỉ import renderer Form/Page thật sự dùng;
// mỗi module tự đăng ký qua decorator Renderer khi được import.

export {
  render, registerRenderer, registerFormItem, registerLocale, setDefaultLocale,
} from 'amis-core';

import 'amis/lib/renderers/Page';
import 'amis/lib/renderers/Action';
import 'amis/lib/renderers/CRUD';
import 'amis/lib/renderers/Table/index';
import 'amis/lib/renderers/Pagination';
import 'amis/lib/renderers/Spinner';
import 'amis/lib/renderers/Tpl';
import 'amis/lib/renderers/Plain';
import 'amis/lib/renderers/Divider';
import 'amis/lib/renderers/Form/InputText';
import 'amis/lib/renderers/Form/InputNumber';
import 'amis/lib/renderers/Form/Textarea';
import 'amis/lib/renderers/Form/Select';
import 'amis/lib/renderers/Form/Hidden';
import 'amis/lib/renderers/Form/InputDate';
import 'amis/lib/renderers/Form/Radios';
import 'amis/lib/renderers/Form/Checkbox';
import 'amis/lib/renderers/Form/Switch';
import 'amis/lib/renderers/Form/InputFile';
import 'amis/lib/renderers/Form/Combo';
import 'amis/lib/renderers/Image';
import 'amis/lib/renderers/Tag';
import 'amis/lib/renderers/Progress';
import 'amis/lib/renderers/Panel';
import 'amis/lib/renderers/Tabs';
import 'amis/lib/renderers/Wrapper';
import 'amis/lib/renderers/Grid';
// Form parity: alert/accordion/modal/slider/checkboxGroup + thanh bước
// wizard. KHÔNG import amis Chart (kéo echarts ~1 MB) — chart dùng SVG
// tự vẽ flw-chart; KHÔNG import amis Wizard (FormStore riêng từng bước,
// biến không phẳng) — wizard dùng flw-wizard + Steps.
import 'amis/lib/renderers/Alert';
import 'amis/lib/renderers/Collapse';
import 'amis/lib/renderers/CollapseGroup';
import 'amis/lib/renderers/Dialog';
import 'amis/lib/renderers/Steps';
import 'amis/lib/renderers/Form/Checkboxes';
import 'amis/lib/renderers/Form/InputRange';
