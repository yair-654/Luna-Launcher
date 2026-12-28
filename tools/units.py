#!/usr/bin/env python3
"""Makes app/src/main/assets/units.txt from Unicode CLDR: every factor and name of a unit is theirs, exact, and none is typed here.

Usage: units.py <units.xml> <en.xml> <he.xml>   (common/supplemental and common/main of github.com/unicode-org/cldr, release-48)

Here is only which units the search knows, the short ways people write them, and what a unit without a target turns into.
"""
import re, sys
import xml.etree.ElementTree as ET
from fractions import Fraction as F

sup, en, he = (ET.parse(p).getroot() for p in sys.argv[1:4])

# The numbers -------------------------------------------------------------------------------------------------------------
consts = {}
def num(s):
    # LDML: everything after the one "/" divides.
    def product(t):
        r = F(1)
        for x in t.split('*'): x = x.strip(); r *= consts[x] if x in consts else F(x)
        return r
    a, _, b = s.partition('/')
    return product(a) / product(b) if b else product(a)
for c in sup.iter('unitConstant'): consts[c.get('constant')] = num(c.get('value'))
conv = {c.get('source'): (c.get('baseUnit'), num(c.get('factor', '1')), num(c.get('offset', '0'))) for c in sup.iter('convertUnit') if not c.get('special')}
prefix = {}
for p in sup.iter('unitPrefix'): prefix[p.get('type')] = F(10) ** int(p.get('power10')) if p.get('power10') else F(2) ** int(p.get('power2'))
powers = {'square': 2, 'cubic': 3}

def one(name):
    """One plain unit, with or without a prefix: its base, factor and offset."""
    if name in conv: return conv[name]
    for p, k in prefix.items():
        if name.startswith(p) and name[len(p):] in conv: b, f, o = conv[name[len(p):]]; return b, f * k, o
    raise KeyError(name)

def dims(base):
    """A base unit as powers of its simplest parts, so that two units can be checked to measure the same thing."""
    out = {}; top, _, low = base.partition('-per-') if not base.startswith('per-') else ('', '', base[4:])
    for part, sign in ((top, 1), (low.replace('-per-', '-'), -1)):
        w = [x for x in part.split('-') if x]; n = 1
        for x in w:
            if x in powers: n = powers[x]
            elif re.match(r'pow\d', x): n = int(x[3:])
            else: out[x] = out.get(x, 0) + sign * n; n = 1
    return {k: v for k, v in out.items() if v}

def value(name):
    top, *low = name.split('-per-'); f = F(1); d = {}; off = F(0)
    for part, sign in [(top, 1)] + [(x, -1) for x in low]:
        w = part.split('-'); n = 1
        while w:
            if w[0] in powers: n = powers[w.pop(0)]; continue
            if w[0].isdigit(): f *= F(int(w.pop(0))) ** sign; continue
            for k in range(len(w), 0, -1):
                try: b, g, o = one('-'.join(w[:k]))
                except KeyError: continue
                w = w[k:]; break
            else: raise KeyError(name)
            f *= g ** (sign * n); off = o
            for x, y in dims(b).items(): d[x] = d.get(x, 0) + sign * n * y
            n = 1
    return f, (off if len(name.split('-')) == 1 else F(0)), {k: v for k, v in d.items() if v}

# The names ---------------------------------------------------------------------------------------------------------------
def names(root):
    out = {}
    for l in root.iter('unitLength'):
        if l.get('type') not in ('long', 'short'): continue
        for u in l.iter('unit'):
            t = u.get('type').partition('-')[2]; e = out.setdefault(t, {'also': []})
            # Arrows stand for "as in the plainer form"; a pattern without a place for the number already says "one".
            pats = {(p.get('count'), p.get('case')): p.text for p in u.iter('unitPattern') if '↑' not in p.text and '{0}' in p.text}
            clean = lambda s: ' '.join(re.sub(r'[\u200e\u200f]| \[IT\]', '', s.replace('{0}', '')).replace('\u00a0', ' ').split())
            if l.get('type') == 'long' and pats:
                many = pats.get(('other', None)) or pats.get(('two', None)) or ''; e['one'] = clean(pats.get(('one', None)) or many); e['many'] = clean(many)
            e['also'] += [clean(x) for x in [u.findtext('displayName') or ''] + list(pats.values()) if '↑' not in x]
    return out
EN, HE = names(en), names(he)

# Which units, and how they are written -----------------------------------------------------------------------------------
# quantity | unit | what it turns into by itself | short ways to write it
LIST = '''
length|meter|foot|m
length|kilometer|mile|km kms
length|centimeter|inch|cm
length|millimeter|inch|mm
length|micrometer|millimeter|um µm μm micron microns
length|nanometer|micrometer|nm
length|inch|centimeter|in " ″ ”
length|foot|meter|ft ' ′ ’
length|yard|meter|yd yds
length|mile|kilometer|mi
length|nautical-mile|kilometer|nmi
length|light-year|kilometer|ly
length|astronomical-unit|kilometer|au
mass|kilogram|pound|kg kgs kilo kilos
mass|gram|ounce|g gr gm
mass|milligram|gram|mg
mass|microgram|milligram|mcg ug µg μg
mass|tonne|kilogram|t mt
mass|pound|kilogram|lb lbs
mass|ounce|gram|oz
mass|stone|kilogram|st
mass|ton|tonne|us ton,us tons,short ton,short tons
mass|carat|gram|ct
temperature|celsius|fahrenheit|c °c centigrade
temperature|fahrenheit|celsius|f °f
temperature|kelvin|celsius|k
volume|liter|gallon|l ltr
volume|milliliter|fluid-ounce|ml cc
volume|centiliter|milliliter|cl
volume|deciliter|milliliter|dl
volume|cubic-meter|liter|m3 cbm cu m
volume|cubic-centimeter|milliliter|cm3
volume|cubic-foot|liter|ft3 cu ft
volume|cubic-inch|milliliter|in3 cu in
volume|gallon|liter|gal gals
volume|gallon-imperial|liter|uk gallon,uk gallons,imperial gallon,imperial gallons,uk gal
volume|quart|liter|qt
volume|pint|milliliter|pt
volume|pint-imperial|milliliter|uk pint,uk pints,imperial pint,imperial pints
volume|cup|milliliter|
volume|fluid-ounce|milliliter|fl oz,floz,fl. oz,fluid ounce,fluid ounces
volume|tablespoon|milliliter|tbsp tbs
volume|teaspoon|milliliter|tsp
volume|barrel|liter|bbl
area|square-meter|square-foot|m2 sqm sq m
area|square-kilometer|square-mile|km2 sq km sqkm
area|square-centimeter|square-inch|cm2 sq cm
area|square-foot|square-meter|ft2 sqft sq ft
area|square-inch|square-centimeter|in2 sq in
area|square-yard|square-meter|yd2 sq yd
area|square-mile|square-kilometer|mi2 sq mi
area|acre|square-meter|ac
area|hectare|acre|ha
area|dunam|square-meter|dunams
speed|kilometer-per-hour|mile-per-hour|km/h kmh kph kmph
speed|mile-per-hour|kilometer-per-hour|mph mi/h
speed|meter-per-second|kilometer-per-hour|m/s mps
speed|knot|kilometer-per-hour|kn kt kts
duration|second|minute|s sec secs
duration|millisecond|second|ms msec
duration|minute|hour|min mins
duration|hour|minute|h hr hrs
duration|day|hour|d
duration|week|day|wk wks
duration|month|day|mo
duration|year|day|yr yrs
duration|decade|year|
duration|century|year|
digital|byte|bit|
digital|kilobyte|megabyte|kb =kB
digital|megabyte|gigabyte|mb
digital|gigabyte|megabyte|gb gig gigs
digital|terabyte|gigabyte|tb
digital|petabyte|terabyte|pb
digital|kibibyte|kilobyte|kib
digital|mebibyte|megabyte|mib
digital|gibibyte|gigabyte|gib
digital|tebibyte|terabyte|tib
digital|bit|byte|
digital|kilobit|kilobyte|=Kb kbit
digital|megabit|megabyte|=Mb mbit
digital|gigabit|gigabyte|=Gb gbit
energy|joule|calorie|j
energy|kilojoule|kilocalorie|kj
energy|calorie|joule|cal
energy|kilocalorie|kilojoule|kcal kcals
energy|kilowatt-hour|kilojoule|kwh
energy|watt-hour|joule|wh
energy|british-thermal-unit-it|kilojoule|btu btus
power|watt|horsepower|w
power|kilowatt|horsepower|kw
power|megawatt|kilowatt|=MW
power|horsepower|kilowatt|hp
pressure|pascal|kilopascal|pa
pressure|hectopascal|millibar|hpa
pressure|kilopascal|pound-force-per-square-inch|kpa
pressure|bar|pound-force-per-square-inch|bars
pressure|millibar|hectopascal|mbar mb
pressure|pound-force-per-square-inch|bar|psi
pressure|atmosphere|bar|atm
pressure|millimeter-ofhg|kilopascal|mmhg mm hg
force|newton|pound-force|n
force|pound-force|newton|lbf
force|kilogram-force|newton|kgf
angle|degree|radian|deg ° degs
angle|radian|degree|rad rads
angle|revolution|degree|rev turn turns
frequency|hertz|kilohertz|hz
frequency|kilohertz|hertz|khz
frequency|megahertz|kilohertz|mhz
frequency|gigahertz|megahertz|ghz
consumption|liter-per-100-kilometer|mile-per-gallon|l/100km,l/100 km,l per 100 km,liters per 100 km,litres per 100 km
consumption|mile-per-gallon|liter-per-100-kilometer|mpg us mpg
consumption|mile-per-gallon-imperial|liter-per-100-kilometer|uk mpg,mpg uk,imperial mpg
consumption|kilometer-per-liter|liter-per-100-kilometer|km/l kml kpl
'''
# CLDR names bytes only by their decimal prefixes, and has no name for these.
MORE = {'kibibyte': 'kibibytes', 'mebibyte': 'mebibytes', 'gibibyte': 'gibibytes', 'tebibyte': 'tebibytes', 'watt-hour': 'watt-hours', 'kilometer-per-liter': 'kilometers per liter', 'centiliter': 'centiliters', 'deciliter': 'deciliters'}
YEAR = consts['sec_per_julian_year']

lines = []; kinds = {}; seen = {}
for row in LIST.strip().split('\n'):
    kind, unit, to, short = row.split('|')
    f, off, d = value(unit)
    # Years and months have no exact length in days: CLDR's year of 365.25 days ties them to the rest.
    rough = d == {'year': 1}
    if rough: f *= YEAR; d = {'second': 1}
    flip = d == {'meter': -2}
    base = {'meter': 2} if flip else d
    assert kinds.setdefault(kind, base) == base, (unit, d, kinds[kind])
    e = EN.get(unit) or {}
    a = e.get('one') or unit.replace('-', ' '); b = e.get('many') or MORE.get(unit) or a + 's'
    if unit in MORE and not e.get('one'): a, b = {'kilometer-per-liter': 'kilometer per liter', 'watt-hour': 'watt-hour'}.get(unit, unit), MORE[unit]
    h = HE.get(unit) or {}
    also = [s.strip() for s in (short.split(',') if ',' in short else [])]
    if not also:
        words = short.split(); i = 0
        while i < len(words):
            if words[i] in ('sq', 'cu', 'us', 'mm') and i + 1 < len(words) and not (words[i] == 'mm' and words[i + 1] != 'hg'): also.append(words[i] + ' ' + words[i + 1]); i += 2
            else: also.append(words[i]); i += 1
    also += [x.lower() for x in [a, b] + e.get('also', [])] + [x.lower() for x in h.get('also', [])] + [unit.replace('-', ' ')]
    if 'square' in unit: also += [x.replace('square', 'sq') for x in (a, b)]
    also += [x.replace('meter', 'metre').replace('liter', 'litre') for x in also if 'meter' in x or 'liter' in x]
    also += [x.replace(' per ', '/') for x in also if ' per ' in x]
    keep = []
    for x in also:
        x = x.replace('²', '2').replace('³', '3').replace('⋅', ' ').strip()
        if not x or x in keep or x == 'π': continue
        if x in seen and seen[x] != unit: continue
        seen[x] = unit; keep.append(x)
    frac = lambda q: str(q.numerator) if q.denominator == 1 else f'{q.numerator}/{q.denominator}'
    lines.append('\t'.join([unit, kind, frac(f), frac(off), ('r' if rough else '') + ('i' if flip else ''), to, a, b, h.get('one') or (h.get('also') or [''])[0], h.get('many') or (h.get('also') or [''])[0], '\x1f'.join(keep)]))
ids = {l.split('\t')[0] for l in lines}
for l in lines: assert l.split('\t')[5] in ids, l
print('# Made by tools/units.py from Unicode CLDR 48. Copyright (c) Unicode, Inc., under the Unicode License v3 (UNITS-LICENSE.txt).')
print('\n'.join(lines))
