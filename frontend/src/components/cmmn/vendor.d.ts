// moddle-xml không khai types; khai tối thiểu phần wrapper cmmnModdle dùng.
declare module 'moddle-xml' {
  export class Reader {
    constructor(options: { model: unknown; lax?: boolean });
    handler(type: string): unknown;
    fromXML(
      xml: string, handler: unknown,
    ): Promise<{ rootElement: Record<string, unknown> }>;
  }
  export class Writer {
    constructor(options?: { format?: boolean });
    toXML(element: unknown): { xml: string };
  }
}
