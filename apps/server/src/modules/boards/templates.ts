import { randomUUID } from 'node:crypto';
import * as Y from 'yjs';
import {
  BOARD_TEMPLATES,
  BOARD_TYPES,
  type BoardTemplate,
  type BoardType,
} from '@syncboard/shared';

export { BOARD_TEMPLATES, BOARD_TYPES, type BoardTemplate, type BoardType };

/** Y.Doc root names shared by the code/markdown clients and server seeds. */
export const CODE_TEXT_ROOT = 'code';
export const CODE_META_ROOT = 'codeMeta';
export const DEFAULT_CODE_LANGUAGE = 'typescript';
export const DEFAULT_MARKDOWN_LANGUAGE = 'markdown';

const JSON_FIELDS = new Set(['style', 'points', 'startBinding', 'endBinding']);

interface TemplatePoint {
  x: number;
  y: number;
}

interface TemplateElement {
  id: string;
  type: 'rectangle' | 'ellipse' | 'arrow' | 'text';
  x: number;
  y: number;
  width: number;
  height: number;
  rotation: number;
  zIndex: string;
  style: {
    fill: string;
    stroke: string;
    strokeWidth: number;
    opacity: number;
    roughness: number;
    fontSize?: number;
  };
  locked: boolean;
  updatedAt: number;
  text?: string;
  points?: TemplatePoint[];
  fontSize?: number;
}

function shape(
  type: 'rectangle' | 'ellipse',
  x: number,
  y: number,
  width: number,
  height: number,
  zIndex: string,
  fill = '#FFFFFF',
  stroke = '#18181B',
  rotation = 0,
): TemplateElement {
  return {
    id: randomUUID(),
    type,
    x,
    y,
    width,
    height,
    rotation,
    zIndex,
    style: {
      fill,
      stroke,
      strokeWidth: 2,
      opacity: 1,
      roughness: 0,
    },
    locked: false,
    updatedAt: Date.now(),
  };
}

function label(
  text: string,
  x: number,
  y: number,
  width: number,
  height: number,
  zIndex: string,
): TemplateElement {
  return {
    id: randomUUID(),
    type: 'text',
    x,
    y,
    width,
    height,
    rotation: 0,
    zIndex,
    style: {
      fill: 'transparent',
      stroke: '#18181B',
      strokeWidth: 0,
      opacity: 1,
      roughness: 0,
      fontSize: 16,
    },
    locked: false,
    updatedAt: Date.now(),
    text,
    fontSize: 16,
  };
}

function arrow(x: number, y: number, dx: number, dy: number, zIndex: string): TemplateElement {
  return {
    id: randomUUID(),
    type: 'arrow',
    x,
    y,
    width: Math.abs(dx),
    height: Math.abs(dy),
    rotation: 0,
    zIndex,
    style: {
      fill: 'transparent',
      stroke: '#18181B',
      strokeWidth: 2,
      opacity: 1,
      roughness: 0,
    },
    locked: false,
    updatedAt: Date.now(),
    points: [
      { x: 0, y: 0 },
      { x: dx, y: dy },
    ],
    startBinding: null,
    endBinding: null,
  } as TemplateElement;
}

function labeledBox(
  type: 'rectangle' | 'ellipse',
  x: number,
  y: number,
  width: number,
  height: number,
  zBase: string,
  text: string,
  fill = '#FFFFFF',
  stroke = '#18181B',
): TemplateElement[] {
  return [
    shape(type, x, y, width, height, zBase, fill, stroke),
    label(text, x + 16, y + height / 2 - 12, width - 32, 24, `${zBase}t`),
  ];
}

function architectureElements(): TemplateElement[] {
  return [
    ...labeledBox('rectangle', 80, 160, 200, 110, 'a0', 'Client'),
    ...labeledBox('rectangle', 400, 160, 210, 110, 'a1', 'API Gateway', '#EFF4FF', '#2563EB'),
    ...labeledBox('rectangle', 720, 90, 210, 100, 'a2', 'Service A'),
    ...labeledBox('rectangle', 720, 250, 210, 100, 'a3', 'Database'),
    arrow(280, 215, 120, 0, 'a4'),
    arrow(610, 195, 110, -55, 'a5'),
    arrow(610, 235, 110, 65, 'a6'),
  ];
}

function flowchartElements(): TemplateElement[] {
  // Decision node uses valid schema element (`rectangle` with amber highlight instead of invalid `diamond`)
  return [
    ...labeledBox('ellipse', 320, 60, 180, 80, 'b0', 'Start', '#EFF4FF', '#2563EB'),
    ...labeledBox('rectangle', 320, 200, 180, 80, 'b1', 'Collect input'),
    ...labeledBox('rectangle', 310, 340, 200, 100, 'b2', 'Valid?', '#FFF9EC', '#9A6A4F'),
    ...labeledBox('ellipse', 320, 500, 180, 80, 'b3', 'Finish'),
    arrow(410, 140, 0, 60, 'b4'),
    arrow(410, 280, 0, 60, 'b5'),
    arrow(410, 440, 0, 60, 'b6'),
  ];
}

function mindmapElements(): TemplateElement[] {
  return [
    ...labeledBox('ellipse', 380, 260, 220, 110, 'c0', 'Idea', '#EFF4FF', '#2563EB'),
    ...labeledBox('rectangle', 80, 100, 180, 70, 'c1', 'Research'),
    ...labeledBox('rectangle', 760, 100, 180, 70, 'c2', 'Design'),
    ...labeledBox('rectangle', 80, 460, 180, 70, 'c3', 'Build'),
    ...labeledBox('rectangle', 760, 460, 180, 70, 'c4', 'Launch'),
    arrow(380, 290, -120, -120, 'c5'),
    arrow(600, 290, 160, -120, 'c6'),
    arrow(380, 340, -120, 120, 'c7'),
    arrow(600, 340, 160, 120, 'c8'),
  ];
}

/** Build a canonical, schema-valid Y.Doc binary state matching `useYDoc.ts` JSON_FIELDS. */
export function buildTemplateState(template: BoardTemplate): Uint8Array<ArrayBuffer> {
  const doc = new Y.Doc();
  const elements = doc.getMap<Y.Map<unknown>>('elements');

  const source =
    template === 'architecture'
      ? architectureElements()
      : template === 'flowchart'
        ? flowchartElements()
        : template === 'mindmap'
          ? mindmapElements()
          : [];

  if (source.length > 0) {
    doc.transact(() => {
      for (const item of source) {
        const node = new Y.Map<unknown>();
        for (const [key, value] of Object.entries(item)) {
          if (value === undefined) continue;
          node.set(key, JSON_FIELDS.has(key) ? JSON.stringify(value) : value);
        }
        elements.set(item.id, node);
      }
    }, 'template-seed');
  }

  return Y.encodeStateAsUpdate(doc) as Uint8Array<ArrayBuffer>;
}

/** Empty Y.Doc state used when no template content is available. */
export function emptyState(): Uint8Array<ArrayBuffer> {
  return Y.encodeStateAsUpdate(new Y.Doc()) as Uint8Array<ArrayBuffer>;
}

/**
 * A code board stores one collaborative Y.Text document plus a tiny metadata
 * map for the language and editable heading. It uses the same Y.Doc as every
 * other board, so snapshots, offline persistence and the WS bridge work as-is.
 */
export function buildCodeBoardState(): Uint8Array<ArrayBuffer> {
  const doc = new Y.Doc();
  const text = doc.getText(CODE_TEXT_ROOT);
  const meta = doc.getMap<string>(CODE_META_ROOT);
  doc.transact(() => {
    meta.set('language', DEFAULT_CODE_LANGUAGE);
    meta.set('title', 'Code board');
    if (text.length === 0) text.insert(0, '');
  }, 'code-board-seed');
  return Y.encodeStateAsUpdate(doc) as Uint8Array<ArrayBuffer>;
}

/**
 * Markdown boards reuse the code roots (same snapshot/offline/WS path) but
 * seed the markdown language so the client renders a live preview.
 */
export function buildMarkdownBoardState(): Uint8Array<ArrayBuffer> {
  const doc = new Y.Doc();
  const text = doc.getText(CODE_TEXT_ROOT);
  const meta = doc.getMap<string>(CODE_META_ROOT);
  doc.transact(() => {
    meta.set('language', DEFAULT_MARKDOWN_LANGUAGE);
    meta.set('title', 'Markdown board');
    if (text.length === 0) text.insert(0, '');
  }, 'markdown-board-seed');
  return Y.encodeStateAsUpdate(doc) as Uint8Array<ArrayBuffer>;
}

/**
 * Replace the live code roots with a snapshot's roots. Callers wrap this in a
 * Y.Doc transaction so the text and metadata change reaches clients together.
 */
export function copyCodeBoardRoots(target: Y.Doc, source: Y.Doc): void {
  const targetText = target.getText(CODE_TEXT_ROOT);
  const sourceText = source.getText(CODE_TEXT_ROOT);
  if (targetText.toString() !== sourceText.toString()) {
    if (targetText.length > 0) targetText.delete(0, targetText.length);
    if (sourceText.length > 0) targetText.insert(0, sourceText.toString());
  }

  const targetMeta = target.getMap<string>(CODE_META_ROOT);
  const sourceMeta = source.getMap<string>(CODE_META_ROOT);
  for (const key of [...targetMeta.keys()]) {
    if (!sourceMeta.has(key)) targetMeta.delete(key);
  }
  sourceMeta.forEach((value, key) => {
    if (targetMeta.get(key) !== value) targetMeta.set(key, value);
  });
}
