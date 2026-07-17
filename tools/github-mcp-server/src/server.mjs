#!/usr/bin/env node

const GITHUB_API_BASE_URL = "https://api.github.com";
const token = process.env.GITHUB_TOKEN || "";

console.error(`[assistant-github-mcp-server] started. token=${token ? "present" : "missing"}`);

const tools = [
  {
    name: "github_get_repository",
    description: "Get GitHub repository metadata, including default branch, visibility, description, owner and repository URL.",
    inputSchema: {
      type: "object",
      properties: {
        owner: { type: "string", description: "Repository owner." },
        repo: { type: "string", description: "Repository name." }
      },
      required: ["owner", "repo"]
    }
  },
  {
    name: "github_get_branch",
    description: "Get a GitHub branch by name, including its latest commit SHA.",
    inputSchema: {
      type: "object",
      properties: {
        owner: { type: "string", description: "Repository owner." },
        repo: { type: "string", description: "Repository name." },
        branch: { type: "string", description: "Branch name." }
      },
      required: ["owner", "repo", "branch"]
    }
  },
  {
    name: "github_list_files",
    description: "List files in a GitHub repository tree for a branch, tag or commit ref.",
    inputSchema: {
      type: "object",
      properties: {
        owner: { type: "string", description: "Repository owner." },
        repo: { type: "string", description: "Repository name." },
        ref: { type: "string", description: "Branch, tag or commit ref." },
        recursive: { type: "boolean", description: "Whether to list files recursively." }
      },
      required: ["owner", "repo", "ref"]
    }
  },
  {
    name: "github_get_file",
    description: "Get text content of a file from a GitHub repository at a branch, tag or commit ref.",
    inputSchema: {
      type: "object",
      properties: {
        owner: { type: "string", description: "Repository owner." },
        repo: { type: "string", description: "Repository name." },
        path: { type: "string", description: "File path in repository." },
        ref: { type: "string", description: "Branch, tag or commit ref." },
        maxChars: { type: "number", description: "Maximum number of characters to return." }
      },
      required: ["owner", "repo", "path", "ref"]
    }
  },
  {
    name: "github_get_pull_request",
    description: "Get GitHub pull request metadata, including title, author, branches, additions, deletions and changed files count.",
    inputSchema: {
      type: "object",
      properties: {
        owner: { type: "string", description: "Repository owner." },
        repo: { type: "string", description: "Repository name." },
        pullNumber: { type: "number", description: "Pull request number." }
      },
      required: ["owner", "repo", "pullNumber"]
    }
  },
  {
    name: "github_get_pull_request_files",
    description: "Get changed files for a GitHub pull request, including file paths, statuses, additions, deletions and patches.",
    inputSchema: {
      type: "object",
      properties: {
        owner: { type: "string", description: "Repository owner." },
        repo: { type: "string", description: "Repository name." },
        pullNumber: { type: "number", description: "Pull request number." }
      },
      required: ["owner", "repo", "pullNumber"]
    }
  },
  {
    name: "github_get_pull_request_diff",
    description: "Get unified diff text for a GitHub pull request.",
    inputSchema: {
      type: "object",
      properties: {
        owner: { type: "string", description: "Repository owner." },
        repo: { type: "string", description: "Repository name." },
        pullNumber: { type: "number", description: "Pull request number." }
      },
      required: ["owner", "repo", "pullNumber"]
    }
  },
  {
    name: "github_create_pull_request_comment",
    description: "Create a timeline comment on a GitHub pull request. Use it to publish generated pull request review text back to GitHub.",
    inputSchema: {
      type: "object",
      properties: {
        owner: { type: "string", description: "Repository owner." },
        repo: { type: "string", description: "Repository name." },
        pullNumber: { type: "number", description: "Pull request number." },
        body: { type: "string", description: "Comment body in Markdown." }
      },
      required: ["owner", "repo", "pullNumber", "body"]
    }
  }
];

process.stdin.setEncoding("utf8");

let buffer = "";
process.stdin.on("data", async (chunk) => {
  buffer += chunk;

  while (true) {
    const newlineIndex = buffer.indexOf("\n");
    if (newlineIndex === -1) return;

    const line = buffer.slice(0, newlineIndex).trim();
    buffer = buffer.slice(newlineIndex + 1);

    if (line.length === 0) continue;
    await handleLine(line);
  }
});

process.stdin.on("end", () => process.exit(0));

async function handleLine(line) {
  let message;

  try {
    message = JSON.parse(line);
  } catch (error) {
    writeError(null, -32700, `Parse error: ${error.message}`);
    return;
  }

  if (message.id === undefined || message.id === null) return;

  try {
    const result = await handleRequest(message);
    writeResult(message.id, result);
  } catch (error) {
    writeError(message.id, -32000, error.message || String(error));
  }
}

async function handleRequest(message) {
  switch (message.method) {
    case "initialize":
      return {
        protocolVersion: message.params?.protocolVersion || "2025-06-18",
        capabilities: { tools: {} },
        serverInfo: {
          name: "assistant-github-mcp-server",
          version: "1.1.0"
        }
      };

    case "tools/list":
      return { tools };

    case "tools/call":
      return await callTool(message.params || {});

    default:
      throw new Error(`Unsupported method: ${message.method}`);
  }
}

async function callTool(params) {
  const name = requireString(params, "name");
  const args = params.arguments || {};
  const startedAt = Date.now();

  try {
    const result = await executeTool(name, args);

    return {
      content: [
        {
          type: "text",
          text: JSON.stringify({ ok: true, tool: name, elapsedMs: Date.now() - startedAt, result }, null, 2)
        }
      ]
    };
  } catch (error) {
    return {
      isError: true,
      content: [
        {
          type: "text",
          text: JSON.stringify({ ok: false, tool: name, elapsedMs: Date.now() - startedAt, message: error.message || String(error) }, null, 2)
        }
      ]
    };
  }
}

async function executeTool(name, args) {
  switch (name) {
    case "github_get_repository": return await getRepository(args);
    case "github_get_branch": return await getBranch(args);
    case "github_list_files": return await listFiles(args);
    case "github_get_file": return await getFile(args);
    case "github_get_pull_request": return await getPullRequest(args);
    case "github_get_pull_request_files": return await getPullRequestFiles(args);
    case "github_get_pull_request_diff": return await getPullRequestDiff(args);
    case "github_create_pull_request_comment": return await createPullRequestComment(args);
    default: throw new Error(`Unknown tool: ${name}`);
  }
}

async function getRepository(args) {
  const owner = requireString(args, "owner");
  const repo = requireString(args, "repo");
  const response = await githubJson(`/repos/${encode(owner)}/${encode(repo)}`);

  return {
    id: response.id,
    name: response.name,
    fullName: response.full_name,
    private: response.private,
    defaultBranch: response.default_branch,
    description: response.description,
    htmlUrl: response.html_url,
    cloneUrl: response.clone_url,
    sshUrl: response.ssh_url,
    owner: response.owner?.login,
    visibility: response.visibility,
    pushedAt: response.pushed_at,
    updatedAt: response.updated_at
  };
}

async function getBranch(args) {
  const owner = requireString(args, "owner");
  const repo = requireString(args, "repo");
  const branch = requireString(args, "branch");
  const response = await githubJson(`/repos/${encode(owner)}/${encode(repo)}/branches/${encode(branch)}`);

  return {
    name: response.name,
    protected: response.protected,
    commit: {
      sha: response.commit?.sha,
      url: response.commit?.url,
      htmlUrl: `https://github.com/${owner}/${repo}/commit/${response.commit?.sha}`
    }
  };
}

async function listFiles(args) {
  const owner = requireString(args, "owner");
  const repo = requireString(args, "repo");
  const ref = requireString(args, "ref");
  const recursive = args.recursive !== false;
  const query = recursive ? "?recursive=1" : "";
  const response = await githubJson(`/repos/${encode(owner)}/${encode(repo)}/git/trees/${encode(ref)}${query}`);

  const files = (response.tree || [])
    .filter((entry) => entry.type === "blob")
    .map((entry) => ({
      path: entry.path,
      mode: entry.mode,
      type: entry.type,
      sha: entry.sha,
      size: entry.size,
      url: entry.url,
      htmlUrl: `https://github.com/${owner}/${repo}/blob/${ref}/${entry.path}`
    }));

  return { ref, sha: response.sha, truncated: response.truncated, files };
}

async function getFile(args) {
  const owner = requireString(args, "owner");
  const repo = requireString(args, "repo");
  const path = requireString(args, "path");
  const ref = requireString(args, "ref");
  const maxChars = optionalNumber(args, "maxChars") || 200000;
  const response = await githubJson(`/repos/${encode(owner)}/${encode(repo)}/contents/${encodePath(path)}?ref=${encodeURIComponent(ref)}`);

  if (Array.isArray(response)) throw new Error(`Path is a directory, not a file: ${path}`);

  const rawContent = response.content || "";
  const content = response.encoding === "base64"
    ? Buffer.from(rawContent.replace(/\n/g, ""), "base64").toString("utf8")
    : rawContent;

  const truncated = content.length > maxChars;
  const returnedContent = truncated ? content.slice(0, maxChars) : content;

  return {
    path: response.path || path,
    sha: response.sha,
    size: response.size,
    encoding: "utf8",
    truncated,
    content: returnedContent,
    htmlUrl: response.html_url,
    downloadUrl: response.download_url
  };
}

async function getPullRequest(args) {
  const owner = requireString(args, "owner");
  const repo = requireString(args, "repo");
  const pullNumber = requireNumber(args, "pullNumber");
  const response = await githubJson(`/repos/${encode(owner)}/${encode(repo)}/pulls/${pullNumber}`);

  return {
    number: response.number,
    title: response.title,
    state: response.state,
    htmlUrl: response.html_url,
    url: response.html_url,
    author: response.user?.login,
    user: {
      login: response.user?.login,
      htmlUrl: response.user?.html_url
    },
    head: {
      ref: response.head?.ref,
      sha: response.head?.sha,
      repo: response.head?.repo?.full_name
    },
    base: {
      ref: response.base?.ref,
      sha: response.base?.sha,
      repo: response.base?.repo?.full_name
    },
    changedFiles: response.changed_files,
    changed_files: response.changed_files,
    additions: response.additions,
    deletions: response.deletions,
    commits: response.commits,
    draft: response.draft,
    mergeable: response.mergeable,
    createdAt: response.created_at,
    updatedAt: response.updated_at
  };
}

async function getPullRequestFiles(args) {
  const owner = requireString(args, "owner");
  const repo = requireString(args, "repo");
  const pullNumber = requireNumber(args, "pullNumber");
  const files = await githubPaginatedJson(`/repos/${encode(owner)}/${encode(repo)}/pulls/${pullNumber}/files?per_page=100`);

  return {
    files: files.map((file) => ({
      filename: file.filename,
      path: file.filename,
      status: file.status,
      additions: file.additions,
      deletions: file.deletions,
      changes: file.changes,
      patch: file.patch,
      sha: file.sha,
      blobUrl: file.blob_url,
      rawUrl: file.raw_url,
      contentsUrl: file.contents_url
    }))
  };
}

async function getPullRequestDiff(args) {
  const owner = requireString(args, "owner");
  const repo = requireString(args, "repo");
  const pullNumber = requireNumber(args, "pullNumber");

  return await githubText(`/repos/${encode(owner)}/${encode(repo)}/pulls/${pullNumber}`, {
    headers: { Accept: "application/vnd.github.v3.diff" }
  });
}

async function createPullRequestComment(args) {
  const owner = requireString(args, "owner");
  const repo = requireString(args, "repo");
  const pullNumber = requireNumber(args, "pullNumber");
  const body = requireString(args, "body");

  const response = await githubJson(`/repos/${encode(owner)}/${encode(repo)}/issues/${pullNumber}/comments`, {
    method: "POST",
    body: JSON.stringify({ body })
  });

  return {
    pullNumber,
    commentId: response.id,
    htmlUrl: response.html_url,
    url: response.html_url,
    body: response.body,
    createdAt: response.created_at,
    updatedAt: response.updated_at
  };
}

async function githubJson(path, options = {}) {
  const response = await githubFetch(path, {
    ...options,
    headers: {
      Accept: "application/vnd.github+json",
      ...(options.headers || {})
    }
  });

  const text = await response.text();
  if (!response.ok) throw new Error(formatGitHubError(response, text));
  return text ? JSON.parse(text) : {};
}

async function githubText(path, options = {}) {
  const response = await githubFetch(path, options);
  const text = await response.text();
  if (!response.ok) throw new Error(formatGitHubError(response, text));
  return text;
}

async function githubPaginatedJson(path, options = {}) {
  const items = [];
  let nextPath = path;

  while (nextPath) {
    const response = await githubFetch(nextPath, {
      ...options,
      headers: {
        Accept: "application/vnd.github+json",
        ...(options.headers || {})
      }
    });

    const text = await response.text();
    if (!response.ok) throw new Error(formatGitHubError(response, text));

    const pageItems = text ? JSON.parse(text) : [];
    if (Array.isArray(pageItems)) items.push(...pageItems);
    nextPath = parseNextLink(response.headers.get("link"));
  }

  return items;
}

async function githubFetch(path, options = {}) {
  const url = path.startsWith("http") ? path : `${GITHUB_API_BASE_URL}${path}`;
  const headers = {
    "User-Agent": "assistant-github-mcp-server",
    "X-GitHub-Api-Version": "2022-11-28",
    ...(options.headers || {})
  };

  if (token) headers.Authorization = `Bearer ${token}`;

  return await fetch(url, {
    ...options,
    headers
  });
}

function parseNextLink(linkHeader) {
  if (!linkHeader) return null;
  const links = linkHeader.split(",");

  for (const link of links) {
    const [urlPart, relPart] = link.split(";").map((part) => part.trim());
    if (relPart === 'rel="next"') {
      const match = urlPart.match(/^<(.+)>$/);
      if (!match) return null;
      const url = new URL(match[1]);
      return `${url.pathname}${url.search}`;
    }
  }

  return null;
}

function formatGitHubError(response, text) {
  let details = text;

  try {
    const parsed = JSON.parse(text);
    details = parsed.message || text;
  } catch (_) {
    // Keep raw text.
  }

  return `GitHub API failed: ${response.status} ${response.statusText}: ${details}`;
}

function writeResult(id, result) {
  process.stdout.write(`${JSON.stringify({ jsonrpc: "2.0", id, result })}\n`);
}

function writeError(id, code, message) {
  process.stdout.write(`${JSON.stringify({ jsonrpc: "2.0", id, error: { code, message } })}\n`);
}

function requireString(object, key) {
  const value = object[key];
  if (typeof value !== "string" || value.length === 0) {
    throw new Error(`Argument '${key}' is required and must be a non-empty string`);
  }
  return value;
}

function requireNumber(object, key) {
  const value = object[key];
  if (typeof value === "number" && Number.isFinite(value)) return value;
  if (typeof value === "string" && value.trim().length > 0) {
    const parsed = Number(value);
    if (Number.isFinite(parsed)) return parsed;
  }
  throw new Error(`Argument '${key}' is required and must be a number`);
}

function optionalNumber(object, key) {
  const value = object[key];
  if (value === undefined || value === null) return null;
  if (typeof value === "number" && Number.isFinite(value)) return value;
  if (typeof value === "string" && value.trim().length > 0) {
    const parsed = Number(value);
    if (Number.isFinite(parsed)) return parsed;
  }
  return null;
}

function encode(value) {
  return encodeURIComponent(value);
}

function encodePath(path) {
  return path.split("/").map((segment) => encodeURIComponent(segment)).join("/");
}
