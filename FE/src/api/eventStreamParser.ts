export interface ParsedServerEvent {
  name: string;
  data: unknown;
}

const DEFAULT_EVENT_NAME = "message";
const EVENT_SEPARATOR = "\n\n";

const parseBlock = (block: string): ParsedServerEvent | null => {
  let name = DEFAULT_EVENT_NAME;
  const dataLines: string[] = [];

  for (const line of block.split("\n")) {
    if (line === "" || line.startsWith(":")) {
      continue;
    }

    const colonIndex = line.indexOf(":");
    const field = colonIndex === -1 ? line : line.slice(0, colonIndex);
    let value = colonIndex === -1 ? "" : line.slice(colonIndex + 1);

    if (value.startsWith(" ")) {
      value = value.slice(1);
    }

    if (field === "event") {
      name = value;
    } else if (field === "data") {
      dataLines.push(value);
    }
  }

  if (dataLines.length === 0) {
    return null;
  }

  const raw = dataLines.join("\n");

  try {
    return { name, data: JSON.parse(raw) };
  } catch {
    return { name, data: raw };
  }
};

export const createEventStreamParser = (
  onEvent: (event: ParsedServerEvent) => void,
) => {
  const decoder = new TextDecoder();
  let buffer = "";

  return (chunk: Uint8Array) => {
    buffer = (buffer + decoder.decode(chunk, { stream: true })).replace(
      /\r\n/g,
      "\n",
    );

    let boundary = buffer.indexOf(EVENT_SEPARATOR);

    while (boundary !== -1) {
      const event = parseBlock(buffer.slice(0, boundary));
      buffer = buffer.slice(boundary + EVENT_SEPARATOR.length);

      if (event) {
        onEvent(event);
      }

      boundary = buffer.indexOf(EVENT_SEPARATOR);
    }
  };
};
