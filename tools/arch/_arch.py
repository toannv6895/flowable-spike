#!/usr/bin/env python3
"""Shared module discovery for tools/arch (step 8c).

Single source of truth for the module list is the root pom ``<modules>``
(step8-design.md section 6): tools derive tier/path from there and never
hard-code a platform path or a module list. Internal dependencies are read
from each module pom (``com.example:spike-<module>``), which generate-poms.py
derives from source imports. Index groups for platform modules live in
``groups.tsv`` beside this file (machine-readable; modules/README.md is the
human index and check-index cross-checks the two).
"""
import pathlib
import re

ROOT = pathlib.Path(__file__).resolve().parents[2]
TIERS = ("kernel", "core", "platform", "surface")
TIER_RANK = {tier: rank for rank, tier in enumerate(TIERS)}

# Index groups for platform modules (step8-design.md section 7). Groups are
# a reading aid only: they create no dependency right and no sub-tier.
GROUPS = {
    "identity-security-audit": "Danh tính, bảo mật & kiểm toán",
    "data-content-query": "Dữ liệu, nội dung & truy vấn",
    "integration-channel": "Tích hợp & kênh",
    "presentation-form": "Trình bày & biểu mẫu",
    "business-operations": "Vận hành nghiệp vụ",
}


class Module:
    def __init__(self, name, tier, path):
        self.name = name
        self.tier = tier
        self.path = path  # repo-relative, e.g. modules/platform/form

    @property
    def artifact(self):
        return f"spike-{self.name}"

    @property
    def package(self):
        return f"com.example.spike.{self.name}"

    @property
    def dir(self):
        return ROOT / self.path

    @property
    def java_root(self):
        return (self.dir / "src/main/java/com/example/spike" / self.name)

    def java_files(self):
        if not self.java_root.is_dir():
            return []
        return sorted(self.java_root.rglob("*.java"))


def modules():
    """All modules from the root pom, ordered by tier then name."""
    root_pom = (ROOT / "pom.xml").read_text(encoding="utf-8")
    found = []
    for entry in re.findall(r"<module>([^<]+)</module>", root_pom):
        match = re.fullmatch(r"modules/(kernel|core|platform|surface)/"
                             r"([a-z]+)", entry.strip())
        if match:
            found.append(Module(match.group(2), match.group(1),
                                entry.strip()))
    return sorted(found, key=lambda m: (TIER_RANK[m.tier], m.name))


def module_map():
    return {m.name: m for m in modules()}


def dependencies():
    """module name -> set of internal module names it depends on (pom)."""
    known = module_map()
    result = {}
    for module in modules():
        pom = module.dir / "pom.xml"
        deps = set()
        if pom.exists():
            for artifact in re.findall(r"<artifactId>spike-([a-z]+)"
                                       r"</artifactId>",
                                       pom.read_text(encoding="utf-8")):
                if artifact in known and artifact != module.name:
                    deps.add(artifact)
        result[module.name] = deps
    return result


def dependents(deps=None):
    deps = dependencies() if deps is None else deps
    result = {name: set() for name in deps}
    for name, targets in deps.items():
        for target in targets:
            result[target].add(name)
    return result


def groups():
    """module name -> index group slug, from groups.tsv (platform only)."""
    path = ROOT / "tools/arch/groups.tsv"
    result = {}
    if path.exists():
        for line in path.read_text(encoding="utf-8").splitlines():
            if not line or line.startswith("#"):
                continue
            name, slug = line.split("\t")[:2]
            result[name.strip()] = slug.strip()
    return result


def group_of(module, group_map=None):
    if module.tier != "platform":
        return module.tier
    group_map = groups() if group_map is None else group_map
    return group_map.get(module.name, "-")
