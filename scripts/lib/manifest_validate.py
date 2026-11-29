#!/usr/bin/env python3
"""Stdlib-only JSON Schema subset validator for ScholarChain experiment manifests.

Work order I13-2 (H13-6). Run with `python3 -I` (isolated mode: no user site, no PYTHON*
variables, the script folder not on sys.path). No third-party module is imported.

Usage:
  python3 -I scripts/lib/manifest_validate.py --check-schema <schema.json>
  python3 -I scripts/lib/manifest_validate.py <schema.json> <manifest.json> [--flatten]

Exit status: 0 valid; 1 invalid (one "INVALID <json path>: <reason>" line per error on standard
error); 2 usage error or unreadable or malformed input (including duplicate object keys, NaN or
Infinity, and a schema keyword this validator does not implement: it fails closed).

--flatten prints the validated manifest as "<dotted path>=<value>" lines (arrays as .0, .1, ...),
one per scalar, for scripts/run-experiment.sh. Values come only from a manifest that passed the
schema; the schema forbids control characters in every string, so a value never spans lines.

Supported keywords: $schema, $id, $defs, $ref (local "#/$defs/<name>" only), title, description,
type (object, array, string, integer, number, boolean; one type per schema), required,
properties, additionalProperties (false or a schema), enum, const, pattern (Python `re`,
re.search; schemas anchor with ^...$), minLength, maxLength, minimum, maximum, minItems,
maxItems, uniqueItems, items (one schema), allOf, if/then (if: a properties/const test).
"""

import json
import math
import re
import sys

SUPPORTED = {
    "$schema", "$id", "$defs", "$ref", "title", "description", "type", "required", "properties",
    "additionalProperties", "enum", "const", "pattern", "minLength", "maxLength", "minimum",
    "maximum", "minItems", "maxItems", "uniqueItems", "items", "allOf", "if", "then",
}
TYPES = {"object", "array", "string", "integer", "number", "boolean"}


class SchemaError(Exception):
    pass


def _no_dupes(pairs):
    out = {}
    for k, v in pairs:
        if k in out:
            raise ValueError("duplicate object key %r" % k)
        out[k] = v
    return out


def _no_constants(name):
    raise ValueError("non-standard JSON number %s" % name)


def load(path):
    with open(path, "r", encoding="utf-8") as f:
        return json.load(f, object_pairs_hook=_no_dupes, parse_constant=_no_constants)


def check_schema(node, root, where="#"):
    if not isinstance(node, dict):
        raise SchemaError("%s: a schema must be an object" % where)
    for k in node:
        if k not in SUPPORTED:
            raise SchemaError("%s: unsupported keyword %r (the validator fails closed)" % (where, k))
    t = node.get("type")
    if t is not None and t not in TYPES:
        raise SchemaError("%s: unsupported type %r" % (where, t))
    if "pattern" in node:
        try:
            re.compile(node["pattern"])
        except re.error as e:
            raise SchemaError("%s: bad pattern: %s" % (where, e))
    if "$ref" in node:
        resolve(root, node["$ref"], where)
    for k in ("properties", "$defs"):
        for name, sub in node.get(k, {}).items():
            check_schema(sub, root, "%s/%s/%s" % (where, k, name))
    for k in ("items", "if", "then"):
        if k in node:
            check_schema(node[k], root, "%s/%s" % (where, k))
    ap = node.get("additionalProperties")
    if isinstance(ap, dict):
        check_schema(ap, root, where + "/additionalProperties")
    elif ap is not None and ap is not False:
        raise SchemaError("%s: additionalProperties must be false or a schema" % where)
    for i, sub in enumerate(node.get("allOf", [])):
        check_schema(sub, root, "%s/allOf/%d" % (where, i))


def resolve(root, ref, where):
    if not isinstance(ref, str) or not ref.startswith("#/$defs/"):
        raise SchemaError("%s: only local #/$defs/<name> references are supported (got %r)" % (where, ref))
    name = ref[len("#/$defs/"):]
    defs = root.get("$defs", {})
    if name not in defs:
        raise SchemaError("%s: unresolved reference %r" % (where, ref))
    return defs[name]


def type_ok(t, v):
    if t == "object":
        return isinstance(v, dict)
    if t == "array":
        return isinstance(v, list)
    if t == "string":
        return isinstance(v, str)
    if t == "boolean":
        return isinstance(v, bool)
    if t == "integer":
        return isinstance(v, int) and not isinstance(v, bool)
    if t == "number":
        return isinstance(v, (int, float)) and not isinstance(v, bool) and math.isfinite(v)
    return False


def validate(node, v, root, path, errors):
    if "$ref" in node:
        validate(resolve(root, node["$ref"], path), v, root, path, errors)
    t = node.get("type")
    if t is not None and not type_ok(t, v):
        errors.append("%s: expected %s" % (path, t))
        return
    if "const" in node and v != node["const"]:
        errors.append("%s: must equal %r" % (path, node["const"]))
    if "enum" in node and v not in node["enum"]:
        errors.append("%s: must be one of %s" % (path, ", ".join(map(str, node["enum"]))))
    if isinstance(v, str):
        if "minLength" in node and len(v) < node["minLength"]:
            errors.append("%s: shorter than %d" % (path, node["minLength"]))
        if "maxLength" in node and len(v) > node["maxLength"]:
            errors.append("%s: longer than %d" % (path, node["maxLength"]))
        if "pattern" in node and re.search(node["pattern"], v) is None:
            errors.append("%s: does not match %s" % (path, node["pattern"]))
        elif "pattern" in node and node["pattern"].endswith("$") and v.endswith("\n"):
            # Python's $ also matches before a final newline; JSON Schema's (ECMA-262) does not.
            errors.append("%s: does not match %s (final newline)" % (path, node["pattern"]))
    if type_ok("number", v):
        if "minimum" in node and v < node["minimum"]:
            errors.append("%s: below %s" % (path, node["minimum"]))
        if "maximum" in node and v > node["maximum"]:
            errors.append("%s: above %s" % (path, node["maximum"]))
    if isinstance(v, list):
        if "minItems" in node and len(v) < node["minItems"]:
            errors.append("%s: fewer than %d items" % (path, node["minItems"]))
        if "maxItems" in node and len(v) > node["maxItems"]:
            errors.append("%s: more than %d items" % (path, node["maxItems"]))
        if node.get("uniqueItems") and len({json.dumps(x, sort_keys=True) for x in v}) != len(v):
            errors.append("%s: items are not unique" % path)
        if "items" in node:
            for i, x in enumerate(v):
                validate(node["items"], x, root, "%s.%d" % (path, i), errors)
    if isinstance(v, dict):
        for k in node.get("required", []):
            if k not in v:
                errors.append("%s: missing required %r" % (path, k))
        props = node.get("properties", {})
        ap = node.get("additionalProperties")
        for k, x in v.items():
            if k in props:
                validate(props[k], x, root, "%s.%s" % (path, k), errors)
            elif ap is False:
                errors.append("%s: unknown property %r" % (path, k))
            elif isinstance(ap, dict):
                validate(ap, x, root, "%s.%s" % (path, k), errors)
    for sub in node.get("allOf", []):
        validate(sub, v, root, path, errors)
    if "if" in node:
        probe = []
        validate(node["if"], v, root, path, probe)
        if not probe and "then" in node:
            validate(node["then"], v, root, path, errors)


def flatten(v, prefix, out):
    if isinstance(v, dict):
        for k in sorted(v):
            flatten(v[k], "%s.%s" % (prefix, k) if prefix else k, out)
    elif isinstance(v, list):
        out.append("%s.length=%d" % (prefix, len(v)))
        for i, x in enumerate(v):
            flatten(x, "%s.%d" % (prefix, i), out)
    elif isinstance(v, bool):
        out.append("%s=%s" % (prefix, "true" if v else "false"))
    else:
        s = str(v)
        if any(ord(c) < 32 or ord(c) == 127 for c in s):
            # Defence in depth: a flattened value never spans lines (fail closed).
            raise ValueError("control character in the value of %s" % prefix)
        out.append("%s=%s" % (prefix, s))


def main(argv):
    try:
        if len(argv) == 2 and argv[0] == "--check-schema":
            schema = load(argv[1])
            check_schema(schema, schema)
            print("SCHEMA-OK %s" % argv[1])
            return 0
        if len(argv) in (2, 3) and (len(argv) == 2 or argv[2] == "--flatten"):
            schema = load(argv[0])
            check_schema(schema, schema)
            manifest = load(argv[1])
            errors = []
            validate(schema, manifest, schema, "$", errors)
            if errors:
                for e in errors:
                    print("INVALID %s" % e, file=sys.stderr)
                return 1
            if len(argv) == 3:
                out = []
                flatten(manifest, "", out)
                print("\n".join(out))
            else:
                print("MANIFEST-OK %s" % argv[1])
            return 0
    except SchemaError as e:
        print("SCHEMA-ERROR %s" % e, file=sys.stderr)
        return 2
    except (OSError, ValueError) as e:
        print("INPUT-ERROR %s" % e, file=sys.stderr)
        return 2
    print(__doc__.split("\n\n")[1], file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
