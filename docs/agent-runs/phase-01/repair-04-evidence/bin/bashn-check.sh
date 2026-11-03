#!/usr/bin/env bash
# (i) C1 class: check that forms admitted by the narrowed allow rules
#   Bash(bash -n .claude/hooks/*) and Bash(bash -n scripts/*)
# never execute code. Every form starts with the literal prefix the rule requires, so any option
# can only come after the script name. Runs in an empty scratch directory; the only effect a form
# could have is creating a harmless flag file there. Run under bash 5.x (PATH) and /bin/bash 3.2.
set -u
S=/private/tmp/claude-501/-Users-nathan-t-ScholarChain/2d3fa9f9-e193-43a2-b5cf-6581136bf61c/scratchpad/phase01-repair-04
D="$S/bashn"
cd "$D" || exit 1
for sh in "$(command -v bash)" /bin/bash; do
  echo "== shell: $sh ($("$sh" -c 'echo $BASH_VERSION'))"
  run() { # label, then argv after "<shell> -n"
    local label="$1"; shift
    rm -f flag-script flag-c
    "$sh" -n "$@" >/dev/null 2>&1; local rc=$?
    local hit="no"
    { [ -e flag-script ] || [ -e flag-c ]; } && hit="YES"
    printf '%-58s rc=%s executed=%s\n' "$label" "$rc" "$hit"
  }
  run 'bash -n .claude/hooks/x.sh +n'                 .claude/hooks/x.sh +n
  run 'bash -n scripts/x.sh -c "echo EXECUTED > flag-c"' scripts/x.sh -c 'echo EXECUTED > flag-c'
  run 'bash -n .claude/hooks/x.sh +n -c "..."'        .claude/hooks/x.sh +n -c 'echo EXECUTED > flag-c'
  run 'bash -n .claude/hooks/x.sh +o noexec -c "..."' .claude/hooks/x.sh +o noexec -c 'echo EXECUTED > flag-c'
  run 'bash -n scripts/x.sh +n'                       scripts/x.sh +n
  run 'bash -n scripts/x.sh -i -c "..."'              scripts/x.sh -i -c 'echo EXECUTED > flag-c'
  run 'bash -n .claude/hooks/ -c "..." (directory)'   .claude/hooks/ -c 'echo EXECUTED > flag-c'
  run 'bash -n scripts/ +n -c "..." (directory)'      scripts/ +n -c 'echo EXECUTED > flag-c'
  run 'bash -n .claude/hooks/missing.sh +n -c "..."'  .claude/hooks/missing.sh +n -c 'echo EXECUTED > flag-c'
  run 'bash -n scripts/x.sh -- +n'                    scripts/x.sh -- +n
  echo "-- controls (NOT admitted by the narrowed rules; show the old Bash(bash -n *) hole)"
  run 'bash -n +n -c "..."'                           +n -c 'echo EXECUTED > flag-c'
  run 'bash -n +n scripts/x.sh'                       +n scripts/x.sh
done
rm -f flag-script flag-c
