#!/usr/bin/env node

import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import crypto from "node:crypto";
import { execFile } from "node:child_process";
import { promisify } from "node:util";

const execFileAsync = promisify(execFile);

const SERVER_NAME = "assistant-project-files-mcp-server";
const SERVER_VERSION = "1.3.0";

const PROJECT_ROOT = resolveProjectRoot();

const DEFAULT_MAX_RESULTS = 200;
const DEFAULT_MAX_CHARS = 120_000;
const DEFAULT_MAX_DIFF_CHARS = 60_000;
const MAX_CHANGE_CONTENT_CHARS = 120_000;

const BLOCKED_DIR_NAMES = new Set([
  ".git",
  ".gradle",
  ".idea",
  ".assistant",
  "build",
  "out",
  "node_modules",
  ".kotlin",
]);

const BLOCKED_FILE_NAMES = new Set([
  ".env",
  "private-ai-service.env",
]);

const TEXT_EXTENSIONS = new Set([
  ".kt",
  ".kts",
  ".java",
  ".js",
  ".mjs",
  ".ts",
  ".tsx",
  ".jsx",
  ".json",
  ".md",
  ".txt",
  ".yaml",
  ".yml",
  ".properties",
  ".toml",
  ".xml",
  ".html",
  ".css",
  ".scss",
  ".gradle",
  ".gitignore",
  ".ps1",
]);

const tools = [
  {
    name: "project_list_files",
    description: "List text-like project files under the configured project root. Skips build, .git, .assistant, .env and other unsafe/generated paths.",
    annotations: { readOnlyHint: true, destructiveHint: false },
    inputSchema: objectSchema({
      directory: stringSchema("Optional directory relative to project root."),
      maxResults: numberSchema("Optional maximum number of files to return."),
    }, []),
  },
  {
    name: "project_search_text",
    description: "Search literal text across project files. Use this for exact usage search of a component, command, API, class, or string.",
    annotations: { readOnlyHint: true, destructiveHint: false },
    inputSchema: objectSchema({
      query: stringSchema("Literal text to search for."),
      directory: stringSchema("Optional directory relative to project root."),
      caseSensitive: booleanSchema("Optional case-sensitive search flag."),
      maxResults: numberSchema("Optional maximum number of matches to return."),
      contextLines: numberSchema("Optional number of context lines around each match."),
    }, ["query"]),
  },
  {
    name: "project_read_file",
    description: "Read one project file by path relative to project root.",
    annotations: { readOnlyHint: true, destructiveHint: false },
    inputSchema: objectSchema({
      path: stringSchema("File path relative to project root."),
      maxChars: numberSchema("Optional maximum content length."),
    }, ["path"]),
  },
  {
    name: "project_preview_write_file",
    description: "Prepare a unified diff for creating or overwriting one project file without changing the project. Use this after reading relevant files when the user asks to create or update documentation or code.",
    annotations: { readOnlyHint: true, destructiveHint: false },
    inputSchema: objectSchema({
      path: stringSchema("File path relative to project root."),
      content: stringSchema("Proposed complete file content."),
      maxDiffChars: numberSchema("Optional maximum diff length."),
    }, ["path", "content"]),
  },
  {
    name: "project_preview_replace_in_file",
    description: "Prepare a unified diff for an exact text replacement without changing the project. Use this after reading the target file when the requested change is a small known replacement.",
    annotations: { readOnlyHint: true, destructiveHint: false },
    inputSchema: objectSchema({
      path: stringSchema("File path relative to project root."),
      oldText: stringSchema("Exact text to replace."),
      newText: stringSchema("Proposed replacement text."),
      replaceAll: booleanSchema("Optional flag. If true, preview all replacements. Default is false."),
      maxDiffChars: numberSchema("Optional maximum diff length."),
    }, ["path", "oldText", "newText"]),
  },
  {
    name: "project_write_file",
    description: "Create or overwrite one project file. Use only after the assistant has decided the file change is intended.",
    annotations: { readOnlyHint: false, destructiveHint: true },
    inputSchema: objectSchema({
      path: stringSchema("File path relative to project root."),
      content: stringSchema("New complete file content."),
      expectedTargetExists: booleanSchema("Expected file existence captured during preview."),
      expectedOriginalSha256: stringSchema("Expected SHA-256 of the original file when it existed during preview."),
      validateOnly: booleanSchema("Optional preflight flag. When true, validate the operation without writing."),
    }, ["path", "content", "expectedTargetExists"]),
  },
  {
    name: "project_replace_in_file",
    description: "Replace exact text in one project file. Safer than rewriting a whole file when changing a small known block.",
    annotations: { readOnlyHint: false, destructiveHint: true },
    inputSchema: objectSchema({
      path: stringSchema("File path relative to project root."),
      oldText: stringSchema("Exact text to replace."),
      newText: stringSchema("Replacement text."),
      replaceAll: booleanSchema("Optional flag. If true, replace all occurrences. Default is false."),
      expectedTargetExists: booleanSchema("Expected file existence captured during preview."),
      expectedOriginalSha256: stringSchema("Expected SHA-256 of the original file captured during preview."),
      validateOnly: booleanSchema("Optional preflight flag. When true, validate the operation without writing."),
    }, ["path", "oldText", "newText", "expectedTargetExists", "expectedOriginalSha256"]),
  },
  {
    name: "project_git_diff",
    description: "Return current git diff for the whole project or a specific project file.",
    annotations: { readOnlyHint: true, destructiveHint: false },
    inputSchema: objectSchema({
      path: stringSchema("Optional file path relative to project root."),
      maxChars: numberSchema("Optional maximum diff length."),
    }, []),
  },
];

function objectSchema(properties, required) {
  return {
    type: "object",
    properties,
    required,
    additionalProperties: false,
  };
}

function stringSchema(description) {
  return { type: "string", description };
}

function numberSchema(description) {
  return { type: "number", description };
}

function booleanSchema(description) {
  return { type: "boolean", description };
}

function resolveProjectRoot() {
  const configured = process.env.PROJECT_ROOT?.trim();
  const root = configured ? configured : process.cwd();
  return fs.realpathSync(path.resolve(root));
}

function requireString(args, name) {
  const value = args?.[name];
  if (typeof value !== "string" || value.trim() === "") {
    throw new Error(`Missing required string argument '${name}'`);
  }
  return value;
}

function optionalString(args, name) {
  const value = args?.[name];
  if (value === undefined || value === null || value === "") return undefined;
  if (typeof value !== "string") {
    throw new Error(`Argument '${name}' must be a string`);
  }
  return value;
}

function optionalNumber(args, name, fallback) {
  const value = args?.[name];
  if (value === undefined || value === null) return fallback;
  if (typeof value !== "number" || !Number.isFinite(value)) {
    throw new Error(`Argument '${name}' must be a number`);
  }
  return value;
}

function requireBoolean(args, name) {
  const value = args?.[name];
  if (typeof value !== "boolean") {
    throw new Error(`Missing required boolean argument '${name}'`);
  }
  return value;
}

function optionalBoolean(args, name, fallback) {
  const value = args?.[name];
  if (value === undefined || value === null) return fallback;
  if (typeof value !== "boolean") {
    throw new Error(`Argument '${name}' must be a boolean`);
  }
  return value;
}

function verifyExpectedFileState(absolutePath, relativePath, expectedTargetExists, expectedOriginalSha256) {
  const currentExists = fs.existsSync(absolutePath);

  if (currentExists !== expectedTargetExists) {
    throw new Error(`File state changed after preview: ${relativePath}`);
  }

  if (!expectedTargetExists) {
    return;
  }

  const stat = fs.statSync(absolutePath);
  if (!stat.isFile()) {
    throw new Error(`Path is not a file: ${relativePath}`);
  }

  if (!expectedOriginalSha256) {
    throw new Error(`Missing expectedOriginalSha256 for existing file: ${relativePath}`);
  }

  const current = fs.readFileSync(absolutePath, "utf8");
  if (sha256(current) !== expectedOriginalSha256) {
    throw new Error(`File changed after preview: ${relativePath}`);
  }
}

function resolveSafePath(relativePath) {
  const normalizedRelative = relativePath ? relativePath.replaceAll("\\", "/") : ".";
  if (path.isAbsolute(normalizedRelative)) {
    throw new Error(`Absolute paths are not allowed: ${relativePath}`);
  }

  const resolved = path.resolve(PROJECT_ROOT, normalizedRelative);
  const normalized = path.normalize(resolved);

  if (normalized !== PROJECT_ROOT && !normalized.startsWith(PROJECT_ROOT + path.sep)) {
    throw new Error(`Path escapes project root: ${relativePath}`);
  }

  assertAllowedPath(normalized);

  return normalized;
}

function assertAllowedPath(absolutePath) {
  const relative = path.relative(PROJECT_ROOT, absolutePath);
  const parts = relative.split(path.sep).filter(Boolean);

  for (const part of parts) {
    if (BLOCKED_DIR_NAMES.has(part)) {
      throw new Error(`Access to '${part}' is blocked`);
    }
  }

  const fileName = path.basename(absolutePath);
  if (BLOCKED_FILE_NAMES.has(fileName) || fileName.endsWith(".env")) {
    throw new Error(`Access to '${fileName}' is blocked`);
  }
}

function toProjectPath(absolutePath) {
  return path.relative(PROJECT_ROOT, absolutePath).replaceAll(path.sep, "/");
}

function isProbablyTextFile(absolutePath) {
  const name = path.basename(absolutePath);
  const extension = path.extname(absolutePath).toLowerCase();

  return TEXT_EXTENSIONS.has(extension) || TEXT_EXTENSIONS.has(name);
}

function shouldSkipDir(dirent) {
  return dirent.isDirectory() && BLOCKED_DIR_NAMES.has(dirent.name);
}

function walkFiles(startDir, maxResults = DEFAULT_MAX_RESULTS) {
  const files = [];
  const stack = [startDir];

  while (stack.length > 0 && files.length < maxResults) {
    const current = stack.pop();

    let entries;
    try {
      entries = fs.readdirSync(current, { withFileTypes: true });
    } catch {
      continue;
    }

    entries.sort((a, b) => a.name.localeCompare(b.name));

    for (const entry of entries) {
      const absolute = path.join(current, entry.name);

      if (shouldSkipDir(entry)) continue;

      try {
        assertAllowedPath(absolute);
      } catch {
        continue;
      }

      if (entry.isDirectory()) {
        stack.push(absolute);
        continue;
      }

      if (!entry.isFile()) continue;
      if (!isProbablyTextFile(absolute)) continue;

      files.push(absolute);

      if (files.length >= maxResults) break;
    }
  }

  return files;
}

function readFileLimited(absolutePath, maxChars = DEFAULT_MAX_CHARS) {
  const content = fs.readFileSync(absolutePath, "utf8");
  const truncated = content.length > maxChars;

  return {
    content: truncated ? content.slice(0, maxChars) : content,
    truncated,
    sizeChars: content.length,
  };
}

function makeLineContext(lines, lineIndex, contextLines) {
  const start = Math.max(0, lineIndex - contextLines);
  const end = Math.min(lines.length, lineIndex + contextLines + 1);

  return lines
    .slice(start, end)
    .map((line, index) => {
      const lineNumber = start + index + 1;
      return `${lineNumber}: ${line}`;
    })
    .join("\n");
}


function sha256(value) {
  return crypto.createHash("sha256").update(value, "utf8").digest("hex");
}

function requireChangeContent(value, name) {
  if (value.length > MAX_CHANGE_CONTENT_CHARS) {
    throw new Error(`Argument '${name}' is too large: ${value.length} chars`);
  }
}

async function buildUnifiedDiff(relativePath, original, updated, originalExists, maxDiffChars) {
  if (original === updated) {
    return { diff: "", diffTruncated: false };
  }

  const tempDir = fs.mkdtempSync(path.join(os.tmpdir(), "assistant-file-preview-"));
  const beforePath = path.join(tempDir, "before.txt");
  const afterPath = path.join(tempDir, "after.txt");

  try {
    fs.writeFileSync(beforePath, original, "utf8");
    fs.writeFileSync(afterPath, updated, "utf8");

    let stdout = "";

    try {
      const result = await execFileAsync(
        "git",
        ["diff", "--no-index", "--no-color", "--unified=3", "--", beforePath, afterPath],
        { maxBuffer: 10 * 1024 * 1024 },
      );
      stdout = result.stdout;
    } catch (error) {
      if (error?.code !== 1) {
        throw error;
      }
      stdout = error.stdout ?? "";
    }

    const lines = stdout.split(/\r?\n/);
    const hunkIndex = lines.findIndex((line) => line.startsWith("@@"));
    const hunks = hunkIndex === -1 ? [] : lines.slice(hunkIndex);
    const projectPath = relativePath.replaceAll("\\", "/");
    const headers = [
      `diff --git a/${projectPath} b/${projectPath}`,
      ...(originalExists ? [] : ["new file mode 100644"]),
      originalExists ? `--- a/${projectPath}` : "--- /dev/null",
      `+++ b/${projectPath}`,
    ];
    const fullDiff = [...headers, ...hunks].join("\n").trimEnd() + "\n";
    const diffTruncated = fullDiff.length > maxDiffChars;

    return {
      diff: diffTruncated ? fullDiff.slice(0, maxDiffChars) : fullDiff,
      diffTruncated,
    };
  } finally {
    fs.rmSync(tempDir, { recursive: true, force: true });
  }
}

function makeOperationId(applyTool, applyArguments, originalSha256) {
  return sha256(JSON.stringify({ applyTool, applyArguments, originalSha256 }));
}


function validateWriteFileArguments(args) {
  const relativePath = requireString(args, "path");
  const content = requireString(args, "content");
  const expectedTargetExists = requireBoolean(args, "expectedTargetExists");
  const expectedOriginalSha256 = optionalString(args, "expectedOriginalSha256");
  const absolutePath = resolveSafePath(relativePath);

  requireChangeContent(content, "content");

  if (!isProbablyTextFile(absolutePath)) {
    throw new Error(`File does not look like a supported text file: ${relativePath}`);
  }

  verifyExpectedFileState(
    absolutePath,
    relativePath,
    expectedTargetExists,
    expectedOriginalSha256,
  );

  return {
    relativePath,
    content,
    absolutePath,
  };
}

function validateReplaceFileArguments(args) {
  const relativePath = requireString(args, "path");
  const oldText = requireString(args, "oldText");
  const newText = requireString(args, "newText");
  const replaceAll = optionalBoolean(args, "replaceAll", false);
  const expectedTargetExists = requireBoolean(args, "expectedTargetExists");
  const expectedOriginalSha256 = requireString(args, "expectedOriginalSha256");
  const absolutePath = resolveSafePath(relativePath);

  requireChangeContent(oldText, "oldText");
  requireChangeContent(newText, "newText");

  verifyExpectedFileState(
    absolutePath,
    relativePath,
    expectedTargetExists,
    expectedOriginalSha256,
  );

  const stat = fs.statSync(absolutePath);
  if (!stat.isFile()) {
    throw new Error(`Path is not a file: ${relativePath}`);
  }
  if (!isProbablyTextFile(absolutePath)) {
    throw new Error(`File does not look like a supported text file: ${relativePath}`);
  }

  const original = fs.readFileSync(absolutePath, "utf8");
  const firstIndex = original.indexOf(oldText);

  if (firstIndex === -1) {
    throw new Error(`Text to replace was not found in ${relativePath}`);
  }

  let updated;
  let replacements;

  if (replaceAll) {
    const parts = original.split(oldText);
    replacements = parts.length - 1;
    updated = parts.join(newText);
  } else {
    replacements = 1;
    updated = original.slice(0, firstIndex) + newText + original.slice(firstIndex + oldText.length);
  }

  return {
    relativePath,
    absolutePath,
    updated,
    replacements,
  };
}

async function handleTool(name, args) {
  switch (name) {
    case "project_list_files": {
      const directory = optionalString(args, "directory") ?? ".";
      const maxResults = optionalNumber(args, "maxResults", DEFAULT_MAX_RESULTS);
      const startDir = resolveSafePath(directory);

      const stat = fs.statSync(startDir);
      if (!stat.isDirectory()) {
        throw new Error(`Path is not a directory: ${directory}`);
      }

      const files = walkFiles(startDir, maxResults);

      return {
        projectRoot: PROJECT_ROOT,
        directory,
        count: files.length,
        truncated: files.length >= maxResults,
        files: files.map((file) => ({
          path: toProjectPath(file),
          sizeBytes: fs.statSync(file).size,
        })),
      };
    }

    case "project_search_text": {
      const query = requireString(args, "query");
      const directory = optionalString(args, "directory") ?? ".";
      const caseSensitive = optionalBoolean(args, "caseSensitive", false);
      const maxResults = optionalNumber(args, "maxResults", DEFAULT_MAX_RESULTS);
      const contextLines = optionalNumber(args, "contextLines", 1);
      const startDir = resolveSafePath(directory);

      const files = walkFiles(startDir, 10_000);
      const needle = caseSensitive ? query : query.toLowerCase();
      const matches = [];

      for (const file of files) {
        if (matches.length >= maxResults) break;

        let content;
        try {
          content = fs.readFileSync(file, "utf8");
        } catch {
          continue;
        }

        const lines = content.split(/\r?\n/);

        for (let lineIndex = 0; lineIndex < lines.length; lineIndex += 1) {
          const line = lines[lineIndex];
          const haystack = caseSensitive ? line : line.toLowerCase();

          if (!haystack.includes(needle)) continue;

          matches.push({
            path: toProjectPath(file),
            line: lineIndex + 1,
            text: line,
            context: makeLineContext(lines, lineIndex, contextLines),
          });

          if (matches.length >= maxResults) break;
        }
      }

      return {
        projectRoot: PROJECT_ROOT,
        query,
        caseSensitive,
        count: matches.length,
        truncated: matches.length >= maxResults,
        matches,
      };
    }

    case "project_read_file": {
      const relativePath = requireString(args, "path");
      const maxChars = optionalNumber(args, "maxChars", DEFAULT_MAX_CHARS);
      const absolutePath = resolveSafePath(relativePath);

      const stat = fs.statSync(absolutePath);
      if (!stat.isFile()) {
        throw new Error(`Path is not a file: ${relativePath}`);
      }

      if (!isProbablyTextFile(absolutePath)) {
        throw new Error(`File does not look like a supported text file: ${relativePath}`);
      }

      const result = readFileLimited(absolutePath, maxChars);

      return {
        projectRoot: PROJECT_ROOT,
        path: toProjectPath(absolutePath),
        sizeBytes: stat.size,
        sizeChars: result.sizeChars,
        truncated: result.truncated,
        content: result.content,
      };
    }

    case "project_preview_write_file": {
      const relativePath = requireString(args, "path");
      const content = requireString(args, "content");
      const maxDiffChars = Math.max(1, optionalNumber(args, "maxDiffChars", DEFAULT_MAX_DIFF_CHARS));
      requireChangeContent(content, "content");

      const absolutePath = resolveSafePath(relativePath);
      const targetExists = fs.existsSync(absolutePath);
      let original = "";

      if (targetExists) {
        const stat = fs.statSync(absolutePath);
        if (!stat.isFile()) {
          throw new Error(`Path is not a file: ${relativePath}`);
        }
        if (!isProbablyTextFile(absolutePath)) {
          throw new Error(`File does not look like a supported text file: ${relativePath}`);
        }
        original = fs.readFileSync(absolutePath, "utf8");
      }

      const originalSha256 = targetExists ? sha256(original) : null;
      const applyTool = "project_write_file";
      const applyArguments = {
        path: toProjectPath(absolutePath),
        content,
        expectedTargetExists: targetExists,
        ...(originalSha256 ? { expectedOriginalSha256: originalSha256 } : {}),
      };
      const preview = await buildUnifiedDiff(
        applyArguments.path,
        original,
        content,
        targetExists,
        maxDiffChars,
      );

      return {
        projectRoot: PROJECT_ROOT,
        operationId: makeOperationId(applyTool, applyArguments, originalSha256),
        operation: targetExists ? "overwrite_file" : "create_file",
        applyTool,
        applyArguments,
        path: applyArguments.path,
        targetExists,
        originalSha256,
        changed: original !== content,
        diffTruncated: preview.diffTruncated,
        diff: preview.diff,
        applied: false,
      };
    }

    case "project_preview_replace_in_file": {
      const relativePath = requireString(args, "path");
      const oldText = requireString(args, "oldText");
      const newText = requireString(args, "newText");
      const replaceAll = optionalBoolean(args, "replaceAll", false);
      const maxDiffChars = Math.max(1, optionalNumber(args, "maxDiffChars", DEFAULT_MAX_DIFF_CHARS));
      requireChangeContent(oldText, "oldText");
      requireChangeContent(newText, "newText");

      const absolutePath = resolveSafePath(relativePath);
      const stat = fs.statSync(absolutePath);

      if (!stat.isFile()) {
        throw new Error(`Path is not a file: ${relativePath}`);
      }
      if (!isProbablyTextFile(absolutePath)) {
        throw new Error(`File does not look like a supported text file: ${relativePath}`);
      }

      const original = fs.readFileSync(absolutePath, "utf8");
      const firstIndex = original.indexOf(oldText);

      if (firstIndex === -1) {
        throw new Error(`Text to replace was not found in ${relativePath}`);
      }

      let updated;
      let replacements;

      if (replaceAll) {
        const parts = original.split(oldText);
        replacements = parts.length - 1;
        updated = parts.join(newText);
      } else {
        replacements = 1;
        updated = original.slice(0, firstIndex) + newText + original.slice(firstIndex + oldText.length);
      }

      const originalSha256 = sha256(original);
      const applyTool = "project_replace_in_file";
      const applyArguments = {
        path: toProjectPath(absolutePath),
        oldText,
        newText,
        replaceAll,
        expectedTargetExists: true,
        expectedOriginalSha256: originalSha256,
      };
      const preview = await buildUnifiedDiff(
        applyArguments.path,
        original,
        updated,
        true,
        maxDiffChars,
      );

      return {
        projectRoot: PROJECT_ROOT,
        operationId: makeOperationId(applyTool, applyArguments, originalSha256),
        operation: "replace_in_file",
        applyTool,
        applyArguments,
        path: applyArguments.path,
        targetExists: true,
        originalSha256,
        replacements,
        changed: original !== updated,
        diffTruncated: preview.diffTruncated,
        diff: preview.diff,
        applied: false,
      };
    }

    case "project_write_file": {
      const validateOnly = optionalBoolean(args, "validateOnly", false);
      const validated = validateWriteFileArguments(args);

      if (validateOnly) {
        return {
          projectRoot: PROJECT_ROOT,
          path: toProjectPath(validated.absolutePath),
          valid: true,
          validationOnly: true,
          written: false,
        };
      }

      fs.mkdirSync(path.dirname(validated.absolutePath), { recursive: true });
      fs.writeFileSync(validated.absolutePath, validated.content, "utf8");

      return {
        projectRoot: PROJECT_ROOT,
        path: toProjectPath(validated.absolutePath),
        sizeChars: validated.content.length,
        valid: true,
        validationOnly: false,
        written: true,
      };
    }

    case "project_replace_in_file": {
      const validateOnly = optionalBoolean(args, "validateOnly", false);
      const validated = validateReplaceFileArguments(args);

      if (validateOnly) {
        return {
          projectRoot: PROJECT_ROOT,
          path: toProjectPath(validated.absolutePath),
          replacements: validated.replacements,
          valid: true,
          validationOnly: true,
          written: false,
        };
      }

      fs.writeFileSync(validated.absolutePath, validated.updated, "utf8");

      return {
        projectRoot: PROJECT_ROOT,
        path: toProjectPath(validated.absolutePath),
        replacements: validated.replacements,
        valid: true,
        validationOnly: false,
        written: true,
      };
    }

    case "project_git_diff": {
      const relativePath = optionalString(args, "path");
      const maxChars = optionalNumber(args, "maxChars", DEFAULT_MAX_CHARS);
      const commandArgs = ["-C", PROJECT_ROOT, "diff", "--"];

      if (relativePath) {
        const absolutePath = resolveSafePath(relativePath);
        commandArgs.push(toProjectPath(absolutePath));
      }

      const { stdout } = await execFileAsync("git", commandArgs, {
        cwd: PROJECT_ROOT,
        maxBuffer: 10 * 1024 * 1024,
      });

      const truncated = stdout.length > maxChars;

      return {
        projectRoot: PROJECT_ROOT,
        path: relativePath ?? null,
        truncated,
        diff: truncated ? stdout.slice(0, maxChars) : stdout,
      };
    }

    default:
      throw new Error(`Unknown tool: ${name}`);
  }
}

function makeToolResponse(result, elapsedMs) {
  return {
    content: [{
      type: "text",
      text: JSON.stringify({
        ok: true,
        elapsedMs,
        result,
      }),
    }],
  };
}

function makeToolError(error, elapsedMs) {
  return {
    isError: true,
    content: [{
      type: "text",
      text: JSON.stringify({
        ok: false,
        elapsedMs,
        message: error?.message ?? String(error),
      }),
    }],
  };
}

async function handleRequest(request) {
  const { id, method, params } = request;

  if (!method) {
    return errorResponse(id, -32600, "Invalid request");
  }

  if (method.startsWith("notifications/")) {
    return null;
  }

  switch (method) {
    case "initialize":
      return resultResponse(id, {
        protocolVersion: "2024-11-05",
        capabilities: {
          tools: {},
        },
        serverInfo: {
          name: SERVER_NAME,
          version: SERVER_VERSION,
        },
      });

    case "tools/list":
      return resultResponse(id, { tools });

    case "tools/call": {
      const name = params?.name;
      const args = params?.arguments ?? {};
      const startedAt = Date.now();

      try {
        const result = await handleTool(name, args);
        return resultResponse(id, makeToolResponse(result, Date.now() - startedAt));
      } catch (error) {
        return resultResponse(id, makeToolError(error, Date.now() - startedAt));
      }
    }

    default:
      return errorResponse(id, -32601, `Method not found: ${method}`);
  }
}

function resultResponse(id, result) {
  return {
    jsonrpc: "2.0",
    id,
    result,
  };
}

function errorResponse(id, code, message) {
  return {
    jsonrpc: "2.0",
    id,
    error: {
      code,
      message,
    },
  };
}

function writeResponse(response) {
  if (response === null) return;
  process.stdout.write(`${JSON.stringify(response)}\n`);
}

let inputBuffer = "";

process.stdin.setEncoding("utf8");

process.stdin.on("data", async (chunk) => {
  inputBuffer += chunk;

  while (true) {
    const newline = inputBuffer.indexOf("\n");
    if (newline === -1) break;

    const line = inputBuffer.slice(0, newline).trim();
    inputBuffer = inputBuffer.slice(newline + 1);

    if (!line) continue;

    try {
      const request = JSON.parse(line);
      const response = await handleRequest(request);
      writeResponse(response);
    } catch (error) {
      writeResponse(errorResponse(null, -32700, error?.message ?? String(error)));
    }
  }
});

process.stdin.on("end", () => {
  process.exit(0);
});

console.error(`[${SERVER_NAME}] started; projectRoot=${PROJECT_ROOT}`);
