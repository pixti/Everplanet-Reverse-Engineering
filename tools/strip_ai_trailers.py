"""git fast-export stream filter: drop AI co-author / attribution lines from commit messages, change nothing else.
Used by tools/backup.sh (stdin -> stdout). Deterministic: the same history always gives the same commit hashes."""
import re
import sys

DROP = re.compile(rb'^\s*(co-authored-by:.*(claude|anthropic|gemini|copilot|openai).*|.*generated with .*claude.*)$', re.I)


def main():
    src, dst = sys.stdin.buffer, sys.stdout.buffer
    in_commit = False
    while True:
        line = src.readline()
        if not line:
            return
        if line.startswith(b'commit '):
            in_commit = True
        elif line.startswith((b'blob', b'tag ', b'reset ')):
            in_commit = False
        if line.startswith(b'data '):
            data = src.read(int(line[5:]))
            if in_commit:                      # the first data block of a commit is its message
                kept = [x for x in data.split(b'\n') if not DROP.match(x)]
                data = b'\n'.join(kept).rstrip() + b'\n'
                in_commit = False
            dst.write(b'data %d\n' % len(data))
            dst.write(data)
        else:
            dst.write(line)


if __name__ == '__main__':
    main()
