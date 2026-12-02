"""Self-test of pure functions with GENERIC invented strings (not cheque images, not cheque data)."""
from idrbt_text_lib import *
L = lambda *a: [(t, c, y) for t, c, y in a]
assert extract_cheque_number(L(("ref 123456 x", .9, .1), ("987654", .95, .9))) == ("987654", 2, .95)
assert extract_cheque_number(L(("12345678", .9, .5)))[0] is None            # run longer than 6 is not a candidate
assert extract_cheque_number(L(("no digits", .9, .5))) == (None, 0, None)
assert extract_ifsc(L(("IFSC: ABCD0123456", .8, .2))) == ("ABCD0123456", .8)
assert extract_ifsc(L(("ABCDO123456", .8, .2)))[0] is None and extract_ifsc(L(("ABCDO123456", .8, .2)), relaxed=True)[0] == "ABCD0123456"
assert extract_ifsc(L(("abcd 0 123456", .7, .2)))[0] == "ABCD0123456"          # spaces/lowercase normalised
assert predict_bank(L(("Axis Bank Ltd", .9, .1))) == "AXIS BANK"
assert predict_bank(L(("nothing", .9, .1))) == "UNKNOWN"
assert predict_bank(L(("canara icici", .9, .1))) == "UNKNOWN"                  # tie -> unknown
assert predict_bank(L(("canara icici", .9, .1)), "ICIC0000001") == "ICICI BANK" # prefix breaks the tie
assert predict_bank(L(("zzz", .9, .1)), "UTIB0000001", use_prefix=False) == "UNKNOWN"
assert wilson(0, 0) == (None, None) and wilson(5, 10)[0] < .5 < wilson(5, 10)[1]
assert mcnemar_exact_p(0, 0) == 1.0 and mcnemar_exact_p(10, 0) < .01 and mcnemar_exact_p(3, 3) == 1.0
assert lev("kitten", "sitting") == 3 and cer("abcd", "abcd") == 0.0 and cer("ab", "") == 1.0
assert contain("abc", "xxabcxx") == 1.0 and contain("abc", "") == 0.0 and 0 < contain("abcd", "abxd") < 1
print("selftest OK")
