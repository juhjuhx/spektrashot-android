"""Rough brace/paren balance checker for Kotlin/C++ sources.

Not a parser: strips line comments, block comments and string/char literals,
then counts braces. Good enough to catch a mangled edit before a full build.

Usage: python scripts/bracecheck.py <file> [<file> ...]
"""
import io
import sys

BACKSLASH = chr(92)


def strip(src):
    out = []
    i = 0
    n = len(src)
    while i < n:
        c = src[i]
        if c == '/' and i + 1 < n and src[i + 1] == '/':
            while i < n and src[i] != '\n':
                i += 1
        elif c == '/' and i + 1 < n and src[i + 1] == '*':
            i += 2
            while i + 1 < n and not (src[i] == '*' and src[i + 1] == '/'):
                i += 1
            i += 2
        elif c == '"' or c == "'":
            quote = c
            i += 1
            while i < n:
                if src[i] == BACKSLASH:
                    i += 2
                    continue
                if src[i] == quote:
                    i += 1
                    break
                i += 1
        else:
            out.append(c)
            i += 1
    return ''.join(out)


bad = False
for path in sys.argv[1:]:
    text = strip(io.open(path, encoding='utf-8').read())
    bra = text.count('{') - text.count('}')
    par = text.count('(') - text.count(')')
    brk = text.count('[') - text.count(']')
    status = 'OK' if bra == 0 and par == 0 and brk == 0 else 'MISMATCH'
    if status != 'OK':
        bad = True
    print('%-8s %-72s braces=%+d parens=%+d brackets=%+d' % (status, path, bra, par, brk))
sys.exit(1 if bad else 0)
