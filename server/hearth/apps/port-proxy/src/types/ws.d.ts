declare module "ws" {
  import type { EventEmitter } from "node:events";
  import type { IncomingMessage, Server as HttpServer } from "node:http";
  import type { Duplex } from "node:stream";

  export interface ClientOptions {
    headers?: Record<string, string> | undefined;
    handshakeTimeout?: number | undefined;
    [key: string]: unknown;
  }

  export interface ServerOptions {
    server?: HttpServer | undefined;
    noServer?: boolean | undefined;
    port?: number | undefined;
    host?: string | undefined;
    path?: string | undefined;
  }

  export class WebSocket extends EventEmitter {
    static readonly CONNECTING: number;
    static readonly OPEN: number;
    static readonly CLOSING: number;
    static readonly CLOSED: number;

    readonly readyState: number;
    readonly bufferedAmount: number;

    constructor(address: string | URL, options?: ClientOptions);

    send(
      data: string | Buffer | Uint8Array,
      opts?: { binary?: boolean } | ((err?: Error) => void),
      cb?: (err?: Error) => void,
    ): void;
    close(code?: number, reason?: string): void;
    terminate(): void;
    ping(data?: unknown): void;
  }

  export class WebSocketServer extends EventEmitter {
    readonly clients: Set<WebSocket>;
    constructor(options?: ServerOptions);
    handleUpgrade(
      req: IncomingMessage,
      socket: Duplex,
      head: Buffer,
      cb: (client: WebSocket, request: IncomingMessage) => void,
    ): void;
    close(cb?: (err?: Error) => void): void;
  }

  export default WebSocket;
}
