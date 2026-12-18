# VanilikaJobs (Paper 1.21.11, Java 21, нужны Vault и EssentialsX)

Сборка: отдельный репозиторий на GitHub, загрузить pom.xml и src, создать .github/workflows/build.yml.
После первого запуска появятся config.yml (общие настройки) и jobs.yml (доходы каждой работы).

## Игрокам
/jobs - меню. ЛКМ по работе: устроиться или подробности, ПКМ: за что платят, Shift+ПКМ: уволиться.
/jobs top - топы. /jobs join|leave <работа>

## Админу (право vanilikajobs.admin)
/jobs boost all 2 60       все работы x2 на 60 минут (/jobs boost miner 3 30 - одна работа, /jobs boost stop)
/jobs setlevel Ник miner 25, /jobs reset Ник, /jobs reload

## Донат-слоты
По умолчанию 2 работы сразу. Больше - через LuckPerms:
/lp group vip permission set vanilikajobs.slots.4 true

## Баланс
Всё меняется в config.yml: money-multiplier (все деньги), xp-multiplier, levels, income-per-level.
Примерно: уровень 10 за 3-4 часа, 50 за 100-150 часов активной игры.
