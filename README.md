# Project Assistant CLI

CLI-инструмент для AI-ассистента разработчика, который отвечает на вопросы о целевом GitHub-проекте с опорой на RAG-индекс и MCP-инструменты.

## Возможности

- подключение к целевому GitHub-репозиторию через MCP server;
- загрузка конфигурации из `assistant.config.json`;
- проверка окружения и подключений через `/status`;
- синхронизация выбранных файлов репозитория через `/sync`;
- построение локального snapshot, chunks и RAG index;
- embeddings через Ollama;
- ответы на вопросы о проекте через `/ask`;
- автоматический выбор источника данных: RAG context или MCP tool;
- вывод источников в виде GitHub-ссылок.

## Commands

### `/config`

Показывает загруженную конфигурацию.

### `/status`

Проверяет:

- настройки целевого репозитория;
- подключение к MCP server;
- наличие `GITHUB_TOKEN`;
- наличие LLM API key;
- настройки embeddings;
- storage path.

### `/sync`

Синхронизирует целевой GitHub-репозиторий и строит RAG index.

### `/ask <question>`

Задаёт вопрос о целевом проекте.

Assistant сначала ищет релевантный context в RAG index. Затем planner решает, достаточно ли snapshot context или нужно вызвать MCP tool. Финальный ответ строится по RAG context и MCP tool results.

### `/commands`

Показывает список команд.

### `/exit`

Завершает CLI.

## Configuration

Локальный config хранится в:

```text
assistant.config.json
```

Этот файл не коммитится.

Пример конфигурации:

```text
assistant.config.example.json
```

В config задаются:

- GitHub repository owner/name/ref;
- include/exclude rules для sync;
- MCP server transport;
- storage path;
- LLM provider/model;
- embeddings provider/model.
