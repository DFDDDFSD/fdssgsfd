# VanilikaCore: плагин сервера Vanilika (Paper 1.21.11, Java 21)

## Как собрать jar на GitHub
1. Создайте репозиторий и загрузите `pom.xml` и папку `src` (Add file -> Upload files).
2. Add file -> Create new file, в имени напишите `.github/workflows/build.yml`, вставьте текст из build.yml.
3. Вкладка Actions -> дождитесь зелёной галочки -> внизу Artifacts -> VanilikaCore.
4. Распакуйте архив, jar положите в `plugins/` и перезапустите сервер.

Ядро сервера: **Paper** (или Purpur). На чистом Vanilla и Spigot плагин не заработает.

## Команды
- `/vanilresi [номер]` - вернуться к сундуку смерти
- `/vanilika` - TPS, память, сущности
- `/vanilika clear` - очистка через 30 секунд (op)
- `/vanilika reload` - перечитать config.yml (op)

Другие плагины очистки предметов и сундуков смерти (ClearLag и т.п.) уберите, чтобы они не мешали.

## Настройки сервера под тариф с 2 ГБ и 1.5 ядра
server.properties:

    view-distance=7
    simulation-distance=5
    sync-chunk-writes=false
    network-compression-threshold=256

spigot.yml (world-settings -> default):

    merge-radius:
      item: 3.5
      exp: 4.0

config/paper-world-defaults.yml:

    environment:
      optimize-explosions: true

Ещё: поставьте плагин Chunky и заранее прогрузите карту, установите границу мира.
Если лагает, `/spark profiler` покажет причину (spark встроен в Paper).
