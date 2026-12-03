#!/bin/bash
# Установка на CT07: выдаёт WRITE_SECURE_SETTINGS, убирает из «режима мыши», запускает.
exec "$(dirname "$0")/scripts/ct07-install.sh" "$(dirname "$0")/build/app.apk" .SnakeActivity
