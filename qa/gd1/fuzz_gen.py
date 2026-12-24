#!/usr/bin/env python3
"""QA F / E2 P2.2: sinh fuzz differential TS<->Java, hạt giống cố định.

Generator CÓ KIỂU: chỉ sinh biểu thức đúng kiểu theo đặc tả đã rõ, oracle
Python độc lập (Decimal, null lan truyền, kiểu chặt, Kleene, lazy
ternary/coalesce/short-circuit theo corpus semantics-001..008). Bên thứ
ba bắt cả hai engine cùng sai một cách.

Vòng fuzz đầu (generator không kiểu, 2026-12-23) bắt 282/10.000 lệch
oracle-vs-spike ở vùng đặc tả chưa chốt: so sánh thứ tự khác kiểu,
bằng nhau với bool, null thắng lỗi kiểu hay ngược lại, coalesce nuốt
lỗi. Các ca đó nằm ở ambiguity_probes.json chờ architect/Toàn chốt —
không đưa vào cổng fuzz cho tới khi đặc tả chốt, tránh cổng đỏ vì
oracle tự chế.

Chạy: python3 fuzz_gen.py --count 10000 --seed 20261223 > fuzz.jsonl
"""
import argparse
import json
import random
import unicodedata
from decimal import Decimal, ROUND_HALF_UP, getcontext

getcontext().prec = 60


def q10(d):
    return d.quantize(Decimal("0.0000000001"), rounding=ROUND_HALF_UP).normalize()


class Gen:
    """Sinh (biểu thức, giá trị) theo kiểu đích: dec|str|bool (đều nullable)."""

    def __init__(self, rng):
        self.r = rng

    def dec(self, depth):
        r = self.r
        if depth <= 0 or r.random() < 0.35:
            v = r.choice([None, Decimal("0"), Decimal("1"), Decimal("-1"),
                          Decimal("0.1"), Decimal("0.2"), Decimal("2.5"),
                          Decimal("-2.5"), Decimal("10"), Decimal("3"),
                          Decimal("9999999999999999"), Decimal("0.005"),
                          Decimal("-0.005"), Decimal("123456.789")])
            return ("(null)" if v is None else f"({v})"), v
        op = r.choice(["+", "-", "*", "/", "%", "round", "abs", "len",
                       "coalesce", "sum", "avg", "count", "?:"])
        if op in "+-*/%":
            ls, lv = self.dec(depth - 1)
            rs, rv = self.dec(depth - 1)
            if lv is None or rv is None:
                return f"({ls} {op} {rs})", None
            if op in "/%" and rv == 0:
                return f"({ls} {op} {rs})", None
            v = {"+" : lv + rv, "-": lv - rv, "*": lv * rv}.get(op)
            if op == "/":
                v = q10(lv / rv)
            if op == "%":
                v = lv - (lv / rv).to_integral_value(rounding="ROUND_DOWN") * rv
            return f"({ls} {op} {rs})", v.normalize()
        if op in ("round", "abs"):
            s, v = self.dec(depth - 1)
            # Spec v2 (docs/expression-spec.md): round(x, n) hai đối số;
            # round(x) một đối số là ngữ nghĩa v1, cả Java+TS v2 đều
            # từ chối EXPRESSION_TYPE_ERROR (integrator sửa oracle
            # 2026-12-23 sau khi fuzz TS lệch 508/10000 đúng lớp này).
            src = f"round({s}, 0)" if op == "round" else f"abs({s})"
            if v is None:
                return src, None
            out = abs(v) if op == "abs" else \
                v.quantize(Decimal("1"), rounding=ROUND_HALF_UP)
            return src, out.normalize()
        if op == "len":
            s, v = self.string(depth - 1)
            return f"len({s})", None if v is None else \
                Decimal(len(unicodedata.normalize("NFC", v)))
        if op == "coalesce":
            s, v = self.dec(depth - 1)
            return f"coalesce({s}, 7)", Decimal(7) if v is None else v
        if op in ("sum", "avg", "count"):
            amounts = [Decimal("0.1"), Decimal("0.2"), None, Decimal("-5")]
            vals = [x for x in amounts if x is not None]
            v = {"sum": sum(vals), "count": Decimal(len(vals)),
                 "avg": q10(sum(vals) / len(vals))}[op]
            return f"{op}(lines.amount)", v.normalize()
        cs, cv = self.boolean(depth - 1)
        ts, tv = self.dec(depth - 1)
        fs, fv = self.dec(depth - 1)
        return f"({cs} ? {ts} : {fs})", None if cv is None else (tv if cv else fv)

    def string(self, depth):
        r = self.r
        if depth <= 0 or r.random() < 0.4:
            v = r.choice([None, "a", "10", "2", "Hồ sơ", "", "OPEN", "đường"])
            return ("(null)" if v is None else f"('{v}')"), v
        op = r.choice(["+", "upper", "lower", "coalesce", "?:"])
        if op == "+":
            ls, lv = self.string(depth - 1)
            rs, rv = self.string(depth - 1)
            return f"({ls} + {rs})", None if lv is None or rv is None else lv + rv
        if op in ("upper", "lower"):
            s, v = self.string(depth - 1)
            return f"{op}({s})", None if v is None else getattr(v, op)()
        if op == "coalesce":
            s, v = self.string(depth - 1)
            return f"coalesce({s}, 'x')", "x" if v is None else v
        cs, cv = self.boolean(depth - 1)
        ts, tv = self.string(depth - 1)
        fs, fv = self.string(depth - 1)
        return f"({cs} ? {ts} : {fs})", None if cv is None else (tv if cv else fv)

    def boolean(self, depth):
        r = self.r
        if depth <= 0 or r.random() < 0.3:
            v = r.choice([True, False, None])
            return ("(null)" if v is None else f"({str(v).lower()})"), v
        op = r.choice(["cmp-dec", "cmp-str", "eq-dec", "eq-str", "eq-mixed",
                       "&&", "||", "!", "contains", "?:"])
        if op in ("cmp-dec", "eq-dec"):
            ls, lv = self.dec(depth - 1)
            rs, rv = self.dec(depth - 1)
            sym = r.choice(["<", ">", "<=", ">="]) if op == "cmp-dec" else \
                r.choice(["==", "!="])
            if lv is None or rv is None:
                if sym in ("==", "!="):
                    eq = lv is None and rv is None
                    return f"({ls} {sym} {rs})", eq if sym == "==" else not eq
                return f"({ls} {sym} {rs})", None
            v = {"<": lv < rv, ">": lv > rv, "<=": lv <= rv, ">=": lv >= rv,
                 "==": lv == rv, "!=": lv != rv}[sym]
            return f"({ls} {sym} {rs})", v
        if op in ("cmp-str", "eq-str"):
            ls, lv = self.string(depth - 1)
            rs, rv = self.string(depth - 1)
            sym = r.choice(["<", ">"]) if op == "cmp-str" else \
                r.choice(["==", "!="])
            if lv is None or rv is None:
                if sym in ("==", "!="):
                    eq = lv is None and rv is None
                    return f"({ls} {sym} {rs})", eq if sym == "==" else not eq
                return f"({ls} {sym} {rs})", None
            ln, rn = unicodedata.normalize("NFC", lv), unicodedata.normalize("NFC", rv)
            v = {"<": ln < rn, ">": ln > rn, "==": ln == rn, "!=": ln != rn}[sym]
            return f"({ls} {sym} {rs})", v
        if op == "eq-mixed":  # '1' == 1 là false (đã chốt trong spec khung)
            ls = f"('{r.choice(['1', 'a', 'OPEN'])}')"
            rs = f"({r.choice(['1', '2.5', '0'])})"
            sym = r.choice(["==", "!="])
            return f"({ls} {sym} {rs})", sym == "!="
        if op in ("&&", "||"):
            ls, lv = self.boolean(depth - 1)
            rs, rv = self.boolean(depth - 1)
            if op == "&&":
                v = False if False in (lv, rv) else (None if None in (lv, rv) else True)
            else:
                v = True if True in (lv, rv) else (None if None in (lv, rv) else False)
            return f"({ls} {op} {rs})", v
        if op == "!":
            s, v = self.boolean(depth - 1)
            return f"(!{s})", None if v is None else not v
        if op == "contains":
            s, v = self.string(depth - 1)
            return f"contains({s}, 'a')", None if v is None else "a" in v
        cs, cv = self.boolean(depth - 1)
        ts, tv = self.boolean(depth - 1)
        fs, fv = self.boolean(depth - 1)
        return f"({cs} ? {ts} : {fs})", None if cv is None else (tv if cv else fv)


def expected(v):
    if v is None:
        return {"t": "null"}
    if isinstance(v, bool):
        return {"t": "bool", "v": v}
    if isinstance(v, Decimal):
        s = format(v.normalize(), "f")
        return {"t": "dec", "v": "0" if s == "-0" else s}
    return {"t": "str", "v": v}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--count", type=int, default=10000)
    ap.add_argument("--seed", type=int, default=20261223)
    args = ap.parse_args()
    scope = {"lines": [{"amount": {"$dec": "0.1"}}, {"amount": {"$dec": "0.2"}},
                       {"amount": None}, {"amount": {"$dec": "-5"}}]}
    for i in range(args.count):
        gen = Gen(random.Random(args.seed * 1000003 + i))
        kind = ["dec", "str", "bool"][i % 3]
        expr, value = {"dec": gen.dec, "str": gen.string,
                       "bool": gen.boolean}[kind](4)
        print(json.dumps({"id": f"fuzz-{i:05d}", "custom": expr,
                          "scope": scope, "expected": expected(value)},
                         ensure_ascii=False))


if __name__ == "__main__":
    main()
