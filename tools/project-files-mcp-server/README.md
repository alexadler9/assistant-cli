# Project Files MCP Server

Local MCP server for controlled project file operations.

Tools:
- project_list_files
- project_search_text
- project_read_file
- project_write_file
- project_replace_in_file
- project_git_diff

The server works inside `PROJECT_ROOT`. If `PROJECT_ROOT` is not set, it uses the current process directory.

Blocked paths include `.git`, `.assistant`, `.gradle`, `.idea`, `build`, `out`, `node_modules`, `.env` files and `private-ai-service.env`.
