// bpmn-moddle không khai types ở entry chính; khai tối thiểu phần dùng.
declare module 'bpmn-moddle' {
  export interface ModdleElement {
    $type: string;
    id?: string;
    [key: string]: unknown;
  }
  export class BpmnModdle {
    constructor(extensions?: Record<string, unknown>);
    create(type: string, attrs?: Record<string, unknown>): ModdleElement;
    toXML(
      element: ModdleElement,
      options?: { format?: boolean },
    ): Promise<{ xml: string }>;
    fromXML(xml: string): Promise<{ rootElement: ModdleElement }>;
  }
}
