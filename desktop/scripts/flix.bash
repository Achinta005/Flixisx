# Sourced by interactive Bash. Only the exact single argument "flix" is special.
_flix_package_action() {
    local scripts
    scripts=$(cd -P -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd) || return
    "$scripts/flix-package" "$1"
}

install() {
    if [[ $# == 1 && $1 == flix ]]; then _flix_package_action install
    else command install "$@"; fi
}
update() {
    if [[ $# == 1 && $1 == flix ]]; then _flix_package_action update
    else command update "$@"; fi
}
uninstall() {
    if [[ $# == 1 && $1 == flix ]]; then _flix_package_action uninstall
    else command uninstall "$@"; fi
}
unstall() {
    if [[ $# == 1 && $1 == flix ]]; then _flix_package_action uninstall
    else command unstall "$@"; fi
}
