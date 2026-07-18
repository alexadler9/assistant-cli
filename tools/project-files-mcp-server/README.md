# Project Files MCP Server

Локальный stdio MCP server для контролируемой работы AI-assistant с файлами целевого проекта.

Server получает корень проекта через `PROJECT_ROOT`. В `assistant-cli` это значение автоматически формируется из `localProject.path`; пользователю не нужно вручную задавать env-переменную.

## Tools

### Read-only

- `project_list_files` — получить список файлов с фильтрами и лимитом;
- `project_search_text` — детерминированно найти все текстовые совпадения в пределах лимитов;
- `project_read_file` — прочитать текущий файл;
- `project_preview_write_file` — построить unified diff создания/перезаписи без записи;
- `project_preview_replace_in_file` — построить unified diff точной замены без записи;
- `project_git_diff` — получить текущий git diff.

Preview tools возвращают структурированный proposal:

- target path;
- apply tool и arguments;
- hash исходного файла;
- unified diff;
- признак truncation.

### Mutating

- `project_write_file` — создать или перезаписать файл;
- `project_replace_in_file` — выполнить точную замену текста.

Mutating tools не предназначены для автономного planner loop. Host вызывает их только после явного подтверждения сохранённого preview.

## Safety

- все пути разрешаются относительно `PROJECT_ROOT`;
- выход за корень проекта запрещён;
- блокируются `.git`, `.assistant`, `.gradle`, `.idea`, `build`, `out`, `node_modules`, env-файлы и `private-ai-service.env`;
- binary/oversized input отклоняется;
- write/replace поддерживают optimistic concurrency через ожидаемое состояние и SHA-256;
- `validateOnly=true` выполняет preflight без записи;
- preview diff строится во временной директории;
- truncated diff помечается явно.

## Проверка вручную

Server использует stdio JSON-RPC и при обычном запуске ждёт stdin:

```powershell
node .\tools\project-files-mcp-server\src\server.mjs
```

Отсутствие текста в консоли в таком режиме нормально.

Проверка синтаксиса:

```powershell
node --check .\tools\project-files-mcp-server\src\server.mjs
```
