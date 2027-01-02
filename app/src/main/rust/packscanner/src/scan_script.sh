is_inst() {
  [ -d "$1/mods" ] || [ -d "$1/config" ] || [ -f "$1/options.txt" ] || [ -f "$1/manifest.json" ] || [ -f "$1/modrinth.index.json" ] || [ -f "$1/mmc-pack.json" ] || [ -f "$1/instance.cfg" ] || [ -f "$1/instance.toml" ]
}
has_ver_file() {
  for f in "$1"/*.jar "$1"/*.json; do [ -f "$f" ] && return 0; done
  return 1
}
copy_file() {
  sz=$(wc -c < "$1" 2>/dev/null)
  [ -n "$sz" ] || return 0
  sz=${sz##* }
  [ -n "$sz" ] || return 0
  if [ "$sz" -le 2097152 ]; then
    printf '%s\t%s\t%s\n' "$2" "$3" "$sz"
    cat "$1"
    printf '\n'
  fi
}
get_field() {
  [ -f "$1" ] || return 0
  v=$(grep -o "\"$2\"[[:space:]]*:[[:space:]]*\"[^\"]*\"" "$1" 2>/dev/null | head -1)
  [ -n "$v" ] || return 0
  v=${v#*:}
  v=${v#*\"}
  v=${v%\"}
  printf '%s' "$v"
}
resolve_jar_id() {
  vers="$1"; cur="$2"; i=0
  while [ "$i" -lt 8 ]; do
    jf="$vers/$cur/$cur.json"
    [ -f "$jf" ] || { echo ""; return 0; }
    jid=$(get_field "$jf" jar)
    [ -n "$jid" ] && { echo "$jid"; return 0; }
    inh=$(get_field "$jf" inheritsFrom)
    if [ -n "$inh" ]; then cur="$inh"; i=$((i+1)); continue; fi
    echo "$cur"; return 0
  done
  echo "$cur"
}
emit_libs() {
  lib="$1/libraries"
  [ -d "$lib" ] || return 0
  pfx=${2:-L}
  for rel in net/fabricmc net/minecraftforge net/neoforged org/quiltmc com/cleanroommc optifine net/minecraft; do
    [ -d "$lib/$rel" ] || continue
    printf '%s\t%s\n' "$pfx" "$lib/$rel"
    for a in "$lib/$rel"/*; do
      [ -d "$a" ] || continue
      printf '%s\t%s\n' "$pfx" "$a"
      for v in "$a"/*; do
        [ -d "$v" ] || continue
        printf '%s\t%s\n' "$pfx" "$v"
        for x in "$v"/*; do
          [ -d "$x" ] || continue
          printf '%s\t%s\n' "$pfx" "$x"
        done
      done
    done
  done
}
emit_mods() {
  md="$1/mods"
  [ -d "$md" ] || return 0
  for m in "$md"/*; do
    [ -f "$m" ] || continue
    n=${m##*/}
    case "$n" in
      *.[jJ][aA][rR]|*.[zZ][iI][pP]|*.[lL][iI][tT][eE][mM][oO][dD]) printf 'M\t%s\n' "$n";;
      *.[dD][iI][sS][aA][bB][lL][eE][dD]|*.[oO][lL][dD])
        base=${n%.[dD][iI][sS][aA][bB][lL][eE][dD]}
        [ "$base" = "$n" ] && base=${n%.[oO][lL][dD]}
        case "$base" in
          *.[jJ][aA][rR]|*.[zZ][iI][pP]|*.[lL][iI][tT][eE][mM][oO][dD]) printf 'MD\t%s\n' "$n";;
        esac
        ;;
    esac
  done
}
emit_configs() {
  cd="$1/config"
  [ -d "$cd" ] || return 0
  for c in "$cd"/*; do
    [ -e "$c" ] || continue
    n=${c##*/}
    case "$n" in .*) continue;; esac
    printf 'C\t%s\n' "$n"
  done
}
dump_inst() {
  d="$1"
  printf 'I\t%s\t%s\tD\n' "$d" "${cur_root:-$d}"
  b=${d##*/}
  [ -f "$d/$b.json" ] && copy_file "$d/$b.json" V "$b/$b.json"
  [ -f "$d/$b.jar" ] && printf 'J\t%s\n' "$b/$b.jar"
  for sub in mods config versions libraries; do
    [ -d "$d/$sub" ] && printf 'X\t%s\n' "$sub"
  done
  for f in modpack.cfg fclversion.cfg manifest.json modrinth.index.json mmc-pack.json instance.cfg instance.toml version.json options.txt; do
    [ -f "$d/$f" ] && copy_file "$d/$f" F "$f"
  done
  emit_mods "$d"
  emit_configs "$d"
  if [ -d "$d/versions" ]; then
    find "$d/versions" -maxdepth 3 -type f \( -name '*.json' -o -name '*.jar' \) 2>/dev/null | while IFS= read -r vf; do
      rel=${vf#"$d/versions/"}
      case "$vf" in
        *.json) copy_file "$vf" V "$rel";;
        *) printf 'J\t%s\n' "$rel";;
      esac
    done
  fi
  for f in "$d"/*.jar; do [ -f "$f" ] && printf 'JAR\t%s\n' "${f##*/}"; done
  for f in "$d"/*.json; do [ -f "$f" ] && printf 'JSON\t%s\n' "${f##*/}"; done
  emit_libs "$d"
  printf 'E\n'
}
dump_fcl_version() {
  d="$1"; root="$2"; id=${d##*/}
  printf 'I\t%s\t%s\tV\n' "$d" "$root"
  found=0; jf=""; jn=""
  if [ -f "$d/$id.json" ]; then jf="$d/$id.json"; jn="$id.json"; found=1; else
    cnt=0; only=""
    for f in "$d"/*.json; do
      [ -f "$f" ] || continue
      cnt=$((cnt+1)); only="$f"
    done
    if [ "$cnt" -eq 1 ]; then jf="$only"; jn=${only##*/}; found=1; fi
  fi
  if [ "$found" -eq 1 ]; then
    copy_file "$jf" V "$id/$id.json"
    printf 'JSON\t%s.json\n' "$id"
  fi
  [ -f "$d/$id.jar" ] && printf 'J\t%s/%s.jar\n' "$id" "$id"
  jid=$(resolve_jar_id "$root/versions" "$id")
  jex=0
  [ -f "$root/versions/$jid/$jid.jar" ] && jex=1
  printf 'JID\t%s\t%s\t%s\n' "$id" "$jid" "$jex"
  iso=0
  if [ -f "$d/modpack.cfg" ] || [ -f "$d/manifest.json" ] || [ -f "$d/modrinth.index.json" ] || [ -f "$d/mmc-pack.json" ]; then iso=1; fi
  if [ -f "$d/fclversion.cfg" ] && grep -q '"isolateGameDir"[[:space:]]*:[[:space:]]*true' "$d/fclversion.cfg" 2>/dev/null; then iso=1; fi
  if [ -d "$d/mods" ] || [ -d "$d/config" ] || [ -f "$d/options.txt" ]; then iso=1; fi
  run="$d"; [ "$iso" -eq 0 ] && run="$root"
  printf 'RUN\t%s\n' "$run"
  for sub in mods config logs crash-reports; do
    [ -d "$run/$sub" ] && printf 'X\t%s\n' "$sub"
  done
  [ -d "$root/libraries" ] && printf 'X\tlibraries\n'
  for f in modpack.cfg fclversion.cfg manifest.json modrinth.index.json mmc-pack.json options.txt version.json; do
    [ -f "$d/$f" ] && copy_file "$d/$f" F "$f"
  done
  if [ "$run" != "$d" ]; then
    for f in options.txt; do
      [ -f "$run/$f" ] && copy_file "$run/$f" F "$f"
    done
  fi
  emit_mods "$run"
  emit_configs "$run"
  printf 'E\n'
}
scan_root() {
  root=${1%/}
  cur_root="$root"
  if [ -d "$root" ]; then printf 'R\t%s\t1\n' "$root"; else printf 'R\t%s\t0\n' "$root"; return 0; fi
  fcl_found=0
  if [ -d "$root/versions" ]; then
    for d in "$root/versions"/*; do
      [ -d "$d" ] || continue
      id=${d##*/}
      case "$id" in .*) continue;; esac
      cnt=0
      for jf in "$d"/*.json; do [ -f "$jf" ] && cnt=$((cnt+1)); done
      if [ -f "$d/$id.json" ] || [ "$cnt" -eq 1 ]; then
        fcl_found=1
        dump_fcl_version "$d" "$root"
      elif is_inst "$d"; then
        fcl_found=1
        dump_inst "$d"
      fi
    done
  fi
  if [ "$fcl_found" -eq 1 ]; then
    emit_libs "$root" RL
    return 0
  fi
  is_inst "$root" && dump_inst "$root"
  if [ -d "$root/instances" ]; then
    for d in "$root/instances"/*; do
      [ -d "$d" ] || continue
      b=${d##*/}
      case "$b" in .*) continue;; esac
      if is_inst "$d" || [ -f "$d/$b.json" ] || has_ver_file "$d"; then dump_inst "$d"; fi
      for f in "$d"/*orge*.jar; do [ -e "$f" ] && { dump_inst "$d"; break; }; done
    done
  fi
  for d in "$root"/*; do
    [ -d "$d" ] || continue
    b=${d##*/}
    case "$b" in
      .*|libraries|assets|cache|logs|crash-reports|saves|screenshots|resourcepacks|shaderpacks|backups|native|jars|versions|instances|config|mods|resources|tmp|temp|download|skin|fcl|zl) continue;;
    esac
    if is_inst "$d"; then dump_inst "$d"; fi
    for s in "$d"/*; do
      [ -d "$s" ] || continue
      sb=${s##*/}
      case "$sb" in .*) continue;; esac
      if is_inst "$s"; then dump_inst "$s"; fi
    done
  done
}
