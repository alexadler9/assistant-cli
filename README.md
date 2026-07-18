# Project Assistant CLI

Kotlin/JVM CLI-песочница для production-like AI-assistant workflows: LLM, RAG, MCP, GitHub automation и работа с локальными файлами проекта.

Ассистент работает с двумя представлениями целевого проекта:

- `repository` — GitHub-репозиторий для remote context, PR/Issues и RAG snapshot;
- `localProject.path` — локальная рабочая копия для точного поиска, чтения, preview diff и подтверждённых изменений файлов.

## Возможности

- интерактивный shell: пользователь формулирует цель обычным текстом;
- RAG по snapshot репозитория для смысловых вопросов;
- детерминированный поиск по локальным файлам для задач, где важна полнота;
- многошаговый tool loop: поиск → чтение найденных файлов → анализ;
- создание и изменение файлов через preview diff;
- применение изменений только после явного подтверждения пользователя;
- проверка состояния файла между preview и apply;
- preflight всего набора изменений до первой записи;
- GitHub MCP для repository, PR и Issues workflows;
- PR review и support assistant поверх GitHub Issues.

## Как устроен file assistant

```text
цель пользователя
→ planner выбирает capabilities по descriptions/schemas
→ read-only MCP tools исследуют проект
→ LLM анализирует найденный контекст
→ preview tool строит unified diff без изменения файлов
→ пользователь подтверждает: да / нет
→ host валидирует сохранённый proposal
→ mutating MCP tool применяет ровно подтверждённую операцию
→ host показывает итоговый git diff
```

RAG не используется как единственный источник истины для запросов «найди все места». Для таких задач агент должен выбрать детерминированный файловый поиск, а затем прочитать релевантные файлы.

## Быстрый старт

Требования:

- JDK для Gradle-проекта;
- Node.js для локальных MCP servers;
- Ollama с embedding model, указанной в config;
- LLM API key;
- `GITHUB_TOKEN` для GitHub-сценариев.

Скопируй пример конфига:

```powershell
Copy-Item .\assistant.config.example.json .\assistant.config.json
```

Укажи целевой GitHub-репозиторий и локальный путь:

```json
{
  "repository": {
    "provider": "github",
    "owner": "alexadler9",
    "name": "agent-playground",
    "ref": "main"
  },
  "localProject": {
    "path": "C:/path/to/agent-playground"
  }
}
```

`assistant.config.json` локальный и не должен коммититься.

Запуск interactive shell:

```powershell
.\gradlew.bat --console=plain -q run
```

## Interactive shell

Можно сразу писать задачу естественным языком:

```text
> Найди все места, где используется TaskStage, и объясни их назначение

> Задокументируй архитектурное решение по memory

> Обнови README по текущим CLI-командам
```

Служебные команды:

| Команда | Назначение |
|---|---|
| `<текст задачи>` | Передать цель ассистенту |
| `/ask <вопрос>` | Явно задать вопрос о целевом проекте |
| `/config` | Показать активную конфигурацию |
| `/status` | Проверить конфиг, secrets, storage и GitHub MCP |
| `/sync` | Получить snapshot GitHub-репозитория и перестроить RAG index |
| `/commands` | Показать помощь |
| `/exit` | Завершить shell |

### Подтверждение файловых изменений

Для change-задачи ассистент сначала показывает:

```text
Предлагаемые изменения (не применены):
<unified diff>

Применить эти изменения? Введите: да / нет
```

- `да`, `yes`, `y` — применить сохранённый proposal;
- `нет`, `no`, `n` — отменить;
- новая задача вместо ответа отменяет старый proposal.

После preview LLM не вызывается повторно для выбора содержимого изменения. Host применяет ровно сохранённые tool arguments, прошедшие runtime validation.

## CLI-команды запуска

```powershell
# Интерактивный режим
.\gradlew.bat --console=plain -q run

# Конфигурация
.\gradlew.bat --console=plain -q run --args="config"

# Snapshot + RAG index
.\gradlew.bat --console=plain -q run --args="index-repository"

# PR review без публикации
.\gradlew.bat --console=plain -q run --args="review-pr --number 42 --dry-run"

# PR review с публикацией
.\gradlew.bat --console=plain -q run --args="review-pr --number 42 --publish"

# Ответ в GitHub Issue без публикации
.\gradlew.bat --console=plain -q run --args="support-answer-issue --number 17 --dry-run"

# Ответ в GitHub Issue с публикацией
.\gradlew.bat --console=plain -q run --args="support-answer-issue --number 17 --publish"
```

Другой config-файл:

```powershell
.\gradlew.bat --console=plain -q run --args="--config C:/path/assistant.config.json"
```

## Safety boundaries

- autonomous loop получает только tools с `readOnlyHint=true`;
- write/replace tools недоступны обычному planner loop;
- preview tools строят diff, но не изменяют проект;
- пути нормализуются и не могут выйти за `localProject.path`;
- служебные каталоги и env-файлы блокируются;
- proposal хранит hash исходного файла;
- apply отклоняется, если файл изменился после preview;
- обрезанный preview diff нельзя применить;
- для multi-file proposal preflight выполняется до первой записи;
- повторное подтверждение уже применённого proposal ничего не делает.

## Конфигурация

Пример находится в `assistant.config.example.json`.

Основные секции:

- `repository` — GitHub target и правила snapshot;
- `localProject.path` — локальная рабочая копия;
- `mcp.servers` — GitHub и project files MCP;
- `storage.path` — snapshot/chunks/index;
- `llm` — provider, model, base URL, имя env-переменной ключа;
- `embeddings` — Ollama endpoint и embedding model.
