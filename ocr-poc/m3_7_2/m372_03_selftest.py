"""Self-test of frozen rules with GENERIC invented tuples (not cheque data) + equivalence with the original frozen strict IFSC function on DEV data only."""
from m372_rules import *; from m372_common import *; from idrbt_text_lib import extract_ifsc
L = lambda *a: list(a)
assert select_cheque_number(L(("123456", .9, .5, .1))) == (None, None, 0)                                    # outside band
assert select_cheque_number(L(("abc 123456 x", .9, .9, .5), ("654321", .9, .9, .2)))[0] == "654321"          # leftmost wins
assert select_cheque_number(L(("123456789012", .8, .95, .3)))[0] == "123456"                                  # longer run -> first 6
assert select_cheque_number(L(("12345", .9, .9, .3), ("99", .9, .9, .1))) == (None, None, 0)                 # too short
assert select_cheque_number(L(("111111 222222", .9, .9, .5)))[0] == "111111"                                  # same line: earliest in text
assert select_cheque_number([])[0] is None
assert select_ifsc(L(("ifsc: abcd0123456", .8, .2, .5)))[0] == "ABCD0123456" and select_ifsc(L(("ABCDO123456", .8, .2, .5))) is None
for impl in ("hybrid", "standard"):
    R = load(impl, DEV); same = sum((select_ifsc(L_)[0] if select_ifsc(L_) else None) == extract_ifsc([(t, c, y) for t, c, y, x in L_])[0] for L_ in R.values()); assert same == 82, (impl, same)
print("selftest OK (frozen strict IFSC identical to original strict rule on all 82 dev images, both pipelines)")
