#!/usr/bin/env python3
"""Sinh baseline denominator từ PALETTE thật trong builder.ts (không chế số).
Form = palette trừ pageOnly; Page = palette trừ userEventListenerButton
(khớp paletteFor + pageUnify.test). Chạy lại khi gate ledger cập nhật."""
import json, re, pathlib
root = pathlib.Path(__file__).resolve().parents[2]
src = (root / 'frontend/src/formspike/builder.ts').read_text()
block = src.split('export const PALETTE: PaletteItem[] = [')[1].split('\n];')[0]
palette = []
for line in block.splitlines():
    m = re.search(r"\{ type: '([^']+)'", line)
    if m:
        palette.append((m.group(1), 'pageOnly: true' in line))
form = [t for t, po in palette if not po]
page = [t for t, po in palette if t != 'userEventListenerButton']
out = {'base': '5f24f7c1', 'palette': len(palette), 'form': form, 'page': page}
dst = root / 'frontend/src/formspike/pageformGateBaseline.json'
dst.write_text(json.dumps(out, indent=2) + '\n')
print(f"palette={len(palette)} form={len(form)} page={len(page)} -> {dst}")
