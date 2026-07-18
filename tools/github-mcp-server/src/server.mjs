#!/usr/bin/env node

const GITHUB_API = "https://api.github.com";
const SERVER_NAME = "assistant-github-mcp-server";
const SERVER_VERSION = "1.1.0";

const tools = [
  {
    name: "github_get_repository",
    description: "Get GitHub repository metadata.",
    annotations: { readOnlyHint: true, destructiveHint: false },
    inputSchema: objectSchema({
      owner: stringSchema("Repository owner."),
      repo: stringSchema("Repository name."),
    }, ["owner", "repo"]),
  },
  {
    name: "github_get_branch",
    description: "Get GitHub branch metadata.",
    annotations: { readOnlyHint: true, destructiveHint: false },
    inputSchema: objectSchema({
      owner: stringSchema("Repository owner."),
      repo: stringSchema("Repository name."),
      branch: stringSchema("Branch name."),
    }, ["owner", "repo", "branch"]),
  },
  {
    name: "github_list_files",
    description: "List repository files for a ref using GitHub git tree API.",
    annotations: { readOnlyHint: true, destructiveHint: false },
    inputSchema: objectSchema({
      owner: stringSchema("Repository owner."),
      repo: stringSchema("Repository name."),
      ref: stringSchema("Branch, tag, or commit SHA."),
    }, ["owner", "repo", "ref"]),
  },
  {
    name: "github_get_file",
    description: "Read one repository file content at a ref.",
    annotations: { readOnlyHint: true, destructiveHint: false },
    inputSchema: objectSchema({
      owner: stringSchema("Repository owner."),
      repo: stringSchema("Repository name."),
      path: stringSchema("File path."),
      ref: stringSchema("Branch, tag, or commit SHA."),
      maxChars: numberSchema("Optional maximum content length."),
    }, ["owner", "repo", "path", "ref"]),
  },
  {
    name: "github_get_pull_request",
    description: "Get pull request metadata.",
    annotations: { readOnlyHint: true, destructiveHint: false },
    inputSchema: objectSchema({
      owner: stringSchema("Repository owner."),
      repo: stringSchema("Repository name."),
      pullNumber: numberSchema("Pull request number."),
    }, ["owner", "repo", "pullNumber"]),
  },
  {
    name: "github_get_pull_request_files",
    description: "List files changed in a pull request.",
    annotations: { readOnlyHint: true, destructiveHint: false },
    inputSchema: objectSchema({
      owner: stringSchema("Repository owner."),
      repo: stringSchema("Repository name."),
      pullNumber: numberSchema("Pull request number."),
    }, ["owner", "repo", "pullNumber"]),
  },
  {
    name: "github_get_pull_request_diff",
    description: "Get pull request unified diff.",
    annotations: { readOnlyHint: true, destructiveHint: false },
    inputSchema: objectSchema({
      owner: stringSchema("Repository owner."),
      repo: stringSchema("Repository name."),
      pullNumber: numberSchema("Pull request number."),
    }, ["owner", "repo", "pullNumber"]),
  },
  {
    name: "github_create_pull_request_comment",
    description: "Create a conversation comment on a pull request. This uses GitHub issue comments API because pull requests are issues.",
    annotations: { readOnlyHint: false, destructiveHint: true },
    inputSchema: objectSchema({
      owner: stringSchema("Repository owner."),
      repo: stringSchema("Repository name."),
      pullNumber: numberSchema("Pull request number."),
      body: stringSchema("Markdown comment body."),
    }, ["owner", "repo", "pullNumber", "body"]),
  },
  {
    name: "github_get_issue",
    description: "Get GitHub issue metadata. Use this as a support ticket context.",
    annotations: { readOnlyHint: true, destructiveHint: false },
    inputSchema: objectSchema({
      owner: stringSchema("Repository owner."),
      repo: stringSchema("Repository name."),
      issueNumber: numberSchema("Issue number."),
    }, ["owner", "repo", "issueNumber"]),
  },
  {
    name: "github_get_issue_comments",
    description: "Get comments for a GitHub issue. Use this as support dialogue history.",
    annotations: { readOnlyHint: true, destructiveHint: false },
    inputSchema: objectSchema({
      owner: stringSchema("Repository owner."),
      repo: stringSchema("Repository name."),
      issueNumber: numberSchema("Issue number."),
    }, ["owner", "repo", "issueNumber"]),
  },
  {
    name: "github_create_issue_comment",
    description: "Create a Markdown comment on a GitHub issue.",
    annotations: { readOnlyHint: false, destructiveHint: true },
    inputSchema: objectSchema({
      owner: stringSchema("Repository owner."),
      repo: stringSchema("Repository name."),
      issueNumber: numberSchema("Issue number."),
      body: stringSchema("Markdown comment body."),
    }, ["owner", "repo", "issueNumber", "body"]),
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

function requireString(args, name) {
  const value = args?.[name];
  if (typeof value !== "string" || value.trim() === "") {
    throw new Error(`Missing required string argument '${name}'`);
  }
  return value;
}

function requireNumber(args, name) {
  const value = args?.[name];
  if (typeof value !== "number" || !Number.isFinite(value)) {
    throw new Error(`Missing required number argument '${name}'`);
  }
  return value;
}

function optionalNumber(args, name) {
  const value = args?.[name];
  if (value === undefined || value === null) return undefined;
  if (typeof value !== "number" || !Number.isFinite(value)) {
    throw new Error(`Argument '${name}' must be a number`);
  }
  return value;
}

function githubHeaders(extra = {}) {
  const token = process.env.GITHUB_TOKEN;
  if (!token) {
    throw new Error("GITHUB_TOKEN is not set");
  }

  return {
    "Accept": "application/vnd.github+json",
    "X-GitHub-Api-Version": "2022-11-28",
    "User-Agent": SERVER_NAME,
    "Authorization": `Bearer ${token}`,
    ...extra,
  };
}

async function githubJson(path, options = {}) {
  const response = await fetch(`${GITHUB_API}${path}`, {
    method: options.method ?? "GET",
    headers: githubHeaders(options.headers),
    body: options.body === undefined ? undefined : JSON.stringify(options.body),
  });

  if (!response.ok) {
    const text = await response.text();
    throw new Error(`GitHub API failed ${response.status} ${response.statusText}: ${text}`);
  }

  if (response.status === 204) return null;
  return await response.json();
}

async function githubText(path, headers) {
  const response = await fetch(`${GITHUB_API}${path}`, {
    method: "GET",
    headers: githubHeaders(headers),
  });

  if (!response.ok) {
    const text = await response.text();
    throw new Error(`GitHub API failed ${response.status} ${response.statusText}: ${text}`);
  }

  return await response.text();
}

async function githubPaginated(path) {
  const items = [];
  let page = 1;

  while (true) {
    const separator = path.includes("?") ? "&" : "?";
    const current = `${path}${separator}per_page=100&page=${page}`;
    const batch = await githubJson(current);

    if (!Array.isArray(batch)) {
      throw new Error(`Expected paginated array from ${path}`);
    }

    items.push(...batch);

    if (batch.length < 100) break;
    page += 1;
  }

  return items;
}

function encodePath(path) {
  return path.split("/").map(encodeURIComponent).join("/");
}

function selectedUser(user) {
  if (!user) return null;
  return {
    login: user.login ?? null,
    id: user.id ?? null,
    type: user.type ?? null,
    html_url: user.html_url ?? null,
    htmlUrl: user.html_url ?? null,
  };
}

function selectedLabel(label) {
  if (typeof label === "string") return { name: label };
  return {
    id: label.id ?? null,
    name: label.name ?? null,
    color: label.color ?? null,
    description: label.description ?? null,
  };
}

function selectedIssue(issue) {
  return {
    id: issue.id ?? null,
    number: issue.number ?? null,
    title: issue.title ?? null,
    state: issue.state ?? null,
    locked: issue.locked ?? null,
    body: issue.body ?? "",
    labels: Array.isArray(issue.labels) ? issue.labels.map(selectedLabel) : [],
    labelNames: Array.isArray(issue.labels)
      ? issue.labels.map((label) => typeof label === "string" ? label : label.name).filter(Boolean)
      : [],
    user: selectedUser(issue.user),
    author: issue.user?.login ?? null,
    assignees: Array.isArray(issue.assignees) ? issue.assignees.map(selectedUser) : [],
    comments: issue.comments ?? null,
    created_at: issue.created_at ?? null,
    createdAt: issue.created_at ?? null,
    updated_at: issue.updated_at ?? null,
    updatedAt: issue.updated_at ?? null,
    html_url: issue.html_url ?? null,
    htmlUrl: issue.html_url ?? null,
    url: issue.url ?? null,
    isPullRequest: Boolean(issue.pull_request),
  };
}

function selectedIssueComment(comment) {
  return {
    id: comment.id ?? null,
    body: comment.body ?? "",
    user: selectedUser(comment.user),
    author: comment.user?.login ?? null,
    created_at: comment.created_at ?? null,
    createdAt: comment.created_at ?? null,
    updated_at: comment.updated_at ?? null,
    updatedAt: comment.updated_at ?? null,
    html_url: comment.html_url ?? null,
    htmlUrl: comment.html_url ?? null,
    url: comment.url ?? null,
  };
}

function selectedPullRequest(pr) {
  return {
    id: pr.id ?? null,
    number: pr.number ?? null,
    title: pr.title ?? null,
    state: pr.state ?? null,
    body: pr.body ?? "",
    html_url: pr.html_url ?? null,
    htmlUrl: pr.html_url ?? null,
    url: pr.url ?? null,
    user: selectedUser(pr.user),
    author: pr.user?.login ?? null,
    head: pr.head ? {
      ref: pr.head.ref ?? null,
      sha: pr.head.sha ?? null,
      repo: pr.head.repo ? {
        full_name: pr.head.repo.full_name ?? null,
        fullName: pr.head.repo.full_name ?? null,
      } : null,
    } : null,
    base: pr.base ? {
      ref: pr.base.ref ?? null,
      sha: pr.base.sha ?? null,
      repo: pr.base.repo ? {
        full_name: pr.base.repo.full_name ?? null,
        fullName: pr.base.repo.full_name ?? null,
      } : null,
    } : null,
    headRef: pr.head?.ref ?? null,
    baseRef: pr.base?.ref ?? null,
    changed_files: pr.changed_files ?? null,
    changedFiles: pr.changed_files ?? null,
    additions: pr.additions ?? null,
    deletions: pr.deletions ?? null,
    comments: pr.comments ?? null,
    review_comments: pr.review_comments ?? null,
    reviewComments: pr.review_comments ?? null,
    commits: pr.commits ?? null,
    created_at: pr.created_at ?? null,
    createdAt: pr.created_at ?? null,
    updated_at: pr.updated_at ?? null,
    updatedAt: pr.updated_at ?? null,
  };
}

function selectedPullRequestFile(file) {
  return {
    sha: file.sha ?? null,
    filename: file.filename ?? null,
    path: file.filename ?? null,
    status: file.status ?? null,
    additions: file.additions ?? null,
    deletions: file.deletions ?? null,
    changes: file.changes ?? null,
    patch: file.patch ?? null,
    blob_url: file.blob_url ?? null,
    blobUrl: file.blob_url ?? null,
    raw_url: file.raw_url ?? null,
    rawUrl: file.raw_url ?? null,
    contents_url: file.contents_url ?? null,
    contentsUrl: file.contents_url ?? null,
  };
}

async function resolveRefToSha(owner, repo, ref) {
  const normalized = ref.replace(/^refs\/heads\//, "");
  try {
    const branch = await githubJson(`/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/branches/${encodeURIComponent(normalized)}`);
    return branch.commit?.sha ?? normalized;
  } catch {
    return ref;
  }
}

async function handleTool(name, args) {
  switch (name) {
    case "github_get_repository": {
      const owner = requireString(args, "owner");
      const repo = requireString(args, "repo");
      const result = await githubJson(`/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}`);
      return {
        id: result.id ?? null,
        name: result.name ?? null,
        full_name: result.full_name ?? null,
        fullName: result.full_name ?? null,
        owner: selectedUser(result.owner),
        private: result.private ?? null,
        html_url: result.html_url ?? null,
        htmlUrl: result.html_url ?? null,
        description: result.description ?? null,
        fork: result.fork ?? null,
        language: result.language ?? null,
        default_branch: result.default_branch ?? null,
        defaultBranch: result.default_branch ?? null,
        created_at: result.created_at ?? null,
        createdAt: result.created_at ?? null,
        updated_at: result.updated_at ?? null,
        updatedAt: result.updated_at ?? null,
        pushed_at: result.pushed_at ?? null,
        pushedAt: result.pushed_at ?? null,
      };
    }

    case "github_get_branch": {
      const owner = requireString(args, "owner");
      const repo = requireString(args, "repo");
      const branch = requireString(args, "branch");
      const result = await githubJson(`/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/branches/${encodeURIComponent(branch)}`);
      return {
        name: result.name ?? null,
        protected: result.protected ?? null,
        commit: result.commit ?? null,
        commitSha: result.commit?.sha ?? null,
        commitUrl: result.commit?.url ?? null,
      };
    }

    case "github_list_files": {
      const owner = requireString(args, "owner");
      const repo = requireString(args, "repo");
      const ref = requireString(args, "ref");
      const sha = await resolveRefToSha(owner, repo, ref);
      const tree = await githubJson(`/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/git/trees/${encodeURIComponent(sha)}?recursive=1`);
      const files = Array.isArray(tree.tree)
        ? tree.tree
            .filter((item) => item.type === "blob")
            .map((item) => ({
              path: item.path,
              type: item.type,
              sha: item.sha,
              size: item.size ?? null,
              url: item.url ?? null,
            }))
        : [];

      return {
        ref,
        sha,
        truncated: tree.truncated ?? false,
        files,
      };
    }

    case "github_get_file": {
      const owner = requireString(args, "owner");
      const repo = requireString(args, "repo");
      const path = requireString(args, "path");
      const ref = requireString(args, "ref");
      const maxChars = optionalNumber(args, "maxChars");

      const result = await githubJson(`/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/contents/${encodePath(path)}?ref=${encodeURIComponent(ref)}`);

      if (Array.isArray(result) || result.type !== "file") {
        throw new Error(`Path is not a file: ${path}`);
      }

      const raw = result.content ?? "";
      const normalized = raw.replace(/\n/g, "");
      const content = result.encoding === "base64"
        ? Buffer.from(normalized, "base64").toString("utf8")
        : raw;

      const truncated = typeof maxChars === "number" && content.length > maxChars;
      const finalContent = truncated ? content.slice(0, maxChars) : content;

      return {
        path: result.path ?? path,
        name: result.name ?? null,
        sha: result.sha ?? null,
        size: result.size ?? null,
        encoding: result.encoding ?? null,
        html_url: result.html_url ?? null,
        htmlUrl: result.html_url ?? null,
        download_url: result.download_url ?? null,
        downloadUrl: result.download_url ?? null,
        content: finalContent,
        truncated,
      };
    }

    case "github_get_pull_request": {
      const owner = requireString(args, "owner");
      const repo = requireString(args, "repo");
      const pullNumber = requireNumber(args, "pullNumber");
      const result = await githubJson(`/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/pulls/${pullNumber}`);
      return selectedPullRequest(result);
    }

    case "github_get_pull_request_files": {
      const owner = requireString(args, "owner");
      const repo = requireString(args, "repo");
      const pullNumber = requireNumber(args, "pullNumber");
      const files = await githubPaginated(`/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/pulls/${pullNumber}/files`);
      return files.map(selectedPullRequestFile);
    }

    case "github_get_pull_request_diff": {
      const owner = requireString(args, "owner");
      const repo = requireString(args, "repo");
      const pullNumber = requireNumber(args, "pullNumber");
      return await githubText(
        `/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/pulls/${pullNumber}`,
        { "Accept": "application/vnd.github.v3.diff" },
      );
    }

    case "github_create_pull_request_comment": {
      const owner = requireString(args, "owner");
      const repo = requireString(args, "repo");
      const pullNumber = requireNumber(args, "pullNumber");
      const body = requireString(args, "body");

      const result = await githubJson(`/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/issues/${pullNumber}/comments`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: { body },
      });

      return {
        pullNumber,
        commentId: result.id ?? null,
        html_url: result.html_url ?? null,
        htmlUrl: result.html_url ?? null,
        url: result.url ?? null,
        body: result.body ?? body,
      };
    }

    case "github_get_issue": {
      const owner = requireString(args, "owner");
      const repo = requireString(args, "repo");
      const issueNumber = requireNumber(args, "issueNumber");
      const result = await githubJson(`/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/issues/${issueNumber}`);
      return selectedIssue(result);
    }

    case "github_get_issue_comments": {
      const owner = requireString(args, "owner");
      const repo = requireString(args, "repo");
      const issueNumber = requireNumber(args, "issueNumber");
      const comments = await githubPaginated(`/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/issues/${issueNumber}/comments`);
      return comments.map(selectedIssueComment);
    }

    case "github_create_issue_comment": {
      const owner = requireString(args, "owner");
      const repo = requireString(args, "repo");
      const issueNumber = requireNumber(args, "issueNumber");
      const body = requireString(args, "body");

      const result = await githubJson(`/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/issues/${issueNumber}/comments`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: { body },
      });

      return {
        issueNumber,
        commentId: result.id ?? null,
        html_url: result.html_url ?? null,
        htmlUrl: result.html_url ?? null,
        url: result.url ?? null,
        body: result.body ?? body,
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

const tokenState = process.env.GITHUB_TOKEN ? "present" : "missing";
console.error(`[${SERVER_NAME}] started; token=${tokenState}`);
