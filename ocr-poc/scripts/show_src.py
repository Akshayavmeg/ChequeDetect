import glob, re
root = "/usr/local/lib/python3.11/site-packages/paddlex/inference"
seen = 0
for f in glob.glob(root + "/**/*.py", recursive=True):
    s = open(f).read()
    for fn in ("_sort_boxes", "_crop_by_polys", "get_minarea_rect_crop", "get_rotate_crop_image", "sort_boxes"):
        for m in re.finditer(r"def " + fn + r"\(.*?(?=\n    def |\ndef |\nclass |\Z)", s, re.S):
            print("##", f.split("inference/")[1], fn); print(m.group(0)[:2200]); print(); seen += 1
print("found", seen)
