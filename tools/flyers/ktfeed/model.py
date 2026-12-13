"""Oferty w formacie WebOffer aplikacji (pl.ktotaniej.data.WebOffer) i wspólne pomocnicze funkcje."""
import re
import unicodedata

# Kategorie aplikacji (slugi jak na lidl.pl, nazwy w strings.xml: cat_*)
FRUIT_VEG = "owoce-i-warzywa"
MEAT = "mieso-i-drob"
FISH = "ryby-i-owoce-morza"
DAIRY = "sery-nabial-i-jaja"
BAKERY = "piekarnia"
PANTRY = "spizarnia"
SWEETS = "slodycze-i-przekaski"
DRINKS = "napoje"
FROZEN = "mrozonki-mrozona-zywnosc"
READY = "dania-gotowe"
HOUSEHOLD = "chemia-i-kosmetyki"
PETS = "dla-zwierzat"
ALCOHOL = "alkohol"  # aplikacja pokazuje dopiero po potwierdzeniu „mam 18 lat”

def fold(text):
    """Małe litery bez polskich znaków: „Śledź” → „sledz”."""
    text = (text or "").lower().replace("ł", "l")
    return "".join(c for c in unicodedata.normalize("NFD", text) if not unicodedata.combining(c))


# Marki chemii i karmy w regułach kategorii – osobno, żeby nazwy promocji pisały je wielką literą
_PET_BRANDS = r"pedigree|whiskas|sheba\b|kitekat|friskies|dreamies|dolina noteci|purina"
_HOUSEHOLD_BRANDS = (r"domestos|ludwik|persil|ariel|lenor|vizir|cillit|fairy|bref\b|pronto\b|cif\b|coccolino|"
                     r"finish\b|nivea|rexona|old spice|elmex|colgate|gliss\b|garnier|fructis|pantene|syoss|"
                     r"palette\b|head ?& ?shoulders|taft\b")
BRAND_WORD = re.compile(r"^(?:" + _PET_BRANDS + "|" + _HOUSEHOLD_BRANDS + r")")

# Reguły po nazwie produktu (początki słów, bez polskich znaków), sprawdzane po kolei.
_NAME_RULES = [
    # bez alkoholu (do 0,5%) to zwykły napój
    (DRINKS, r"bezalkohol|0[,.]0 ?%|piccolo|szampan\w* dla dzieci"),
    # słodycze z rumem albo likierem to słodycze
    (SWEETS, r"czekolad|cukierk|pralin|bombonier|trufl|wafl|baton|ciast|pierniczk"),
    (ALCOHOL, r"piw[oa]\b|wodk|whisk|wino\b|wina\b|win[oa] (czerwone|biale|rozowe|musujace)|likier|brandy|gin\b|"
              r"rum\b|nalewk|szampan(?!sk)|prosecco|cydr|alk\.|radler|lager\b|koniak|cognac|tequila|aperitif|"
              r"vermouth|wermut|bourbon|vodka|spirytus|miod pitny|aperol|martini|"
              r"tyskie|zubr\b|harnas|warka\b|okocim|ksiazece|heineken|carlsberg|desperados|somersby|kozel\b|"
              r"pilsner|kasztelan|zoladkowa|soplica|wyborowa|absolwent|finlandia|smirnoff|jagermeister|"
              r"jack daniel|jameson|ballantine|johnnie walker|metaxa|stock prestige"),
    (PETS, r"karm[aey]|dla (psa|kota|psow|kotow)|zwirek|" + _PET_BRANDS),
    (HOUSEHOLD, r"plyn do|proszek do|zel do (prania|myc)|kapsulk|papier toalet|recznik[i ]*pap|chusteczk|szampon|"
                r"mydl|pasta do zeb|dezodorant|antyperspir|odswiezacz|tabletki do zmyw|worki na smieci|pieluch|"
                r"sciereczk|gabk|zel pod prysznic|srodek do czyszcz|"
                r"piana czyszcz|do twarzy|balsam do|krem do (rak|twarzy|ciala)|"
                # promocje na całe marki i działy: „Wszystkie produkty Fairy”, „kosmetyki do włosów”
                r"kosmety|higien|do wlosow|koloryzacji|do plukania|do prania|do mycia|zmywar|jamy ustnej|"
                r"szczoteczk|papier\w* do pieczenia|foli\w* alumin|" + _HOUSEHOLD_BRANDS),
    (FROZEN, r"mrozon|lody\b|lod[ay]? |frosta|hortex warzywa"),
    (READY, r"pierog|uszk[ai]|golabk|krokiet|zup[ay]|danie|lasagn|nalesnik|kopytk|pyz|kluski slaskie|bigos|flaki|"
            r"pizz|barszcz|sushi|hummus|sajgonk|pinsa|zupk|posilek|nuggets|chinkali"),
    (FISH, r"ryb[ay]?\b|rybn|sledz|losos|makrel|karp|dorsz|tunczyk|krewet|pstrag|mintaj|morszczuk|sardynk|"
           r"paluszki surimi|owoce morza|szprot|mirun|halibut|tilapi|panga\b|sandacz|leszcz|szczupak|sielaw|turbot|"
           r"dorad|labraks|okon|amur\b|wegorz|karmazyn|mul[ei]\b|kalmar|osmiornic|przegrzeb|maslan\w* ryb"),
    (SWEETS, r"czekolad|bombonier|jablecznik|sernik|makowiec|bezy\b|beza\b|lizak|slodycz|baton|chips|chrupk|wafl|wafel|ciast|zelk|galaretk|przekask|"
             r"orzesz|orzech|paluszk|krakers|popcorn|pralin|cukierk|piernik|deser|wafelek|sezamk|herbatnik|"
             r"biszkopt|delicje|pianki|jajko niespodz|goferk|panettone|sekacz|babka|keks|strucl|makowiec|kajmak|"
             r"marlenk|tort|figurk|masa krowk|krowki|mieszank studenck|bakali|smiejzelk|kule sniezne|draze|praliny|"
             r"trufl|opolank|batonik|ptasie mleczko|alpejskie mleczko|slomk|prazynk|migdal|nerkow|rodzyn|"
             r"pistacj|laskow|marmolad|ciastk|markiz|pierniczk|wafelk|faworki|kinder|raffaello|ferrero|kitkat|kit kat|"
             r"dzwoneczk|katarzynk|prince polo|goralki|pestki|marcepan|kuwertur|mus\b|musy\b|pudding|chalwa|magic stars|torcik|merci\b|specjaly serowe"),
    (PANTRY, r"konfitur|pesto\b|skrobi|konserw|marynow|podgrzyb|borowik|grzyby|suszon|w zalewie|koncentrat|przecier|pomidory krojone|groszek|kukurydz|fasol|"
             r"ciecierzyc|soczewic|makaron|spaghetti|tortellini|ryz\b|kasz|maka|olej|oliw|ocet|przypraw|"
             r"sol\b|cukier|sos\b|ketchup|majonez|musztard|chrzan|miod|dzem|powidl|platki|musli|granol|"
             r"zelatyn|budyn|kisiel|drozdz|aromat|bulion|kostk|nutella|krem czekoladowy|maslo orzech|tortill|"
             r"buraczki|ogorki konserw|papryka konserw|grzyby|kakao|zurawin|korniszon|pulpa pomidor|passata|"
             r"salatka jarzyn|susz\b|suszu\b|masa makowa|mak\b|maku\b|zakwas|majeranek|oregano|bazylia suszon"),
    (DRINKS, r"kombuch|wod[ay]\b|woda|sok\b|soki|napoj|nektar|kawa|kawy|herbat|syrop|kwas chlebowy|lemoniad|cola|"
             r"pepsi|energetyk|izoton|kompot|napar|kakao rozpuszcz"),
    (DAIRY, r"mlek|mleczn|zottarell|mozzarell|ser\b|sery|serek|twarog|jogurt|kefir|maslan|smietan|smietank|maslo|masla|jaj[ae]|"
            r"mozzarell|gouda|edamer|parmez|mascarpone|feta|camembert|brie|budyn mleczny|margaryn|twarozek|"
            r"ricott|halloumi|skyr|maslank|burrat|fantasia|danio|mix tluszczow|actimel"),
    (MEAT, r"mielonk|mies|mieso|wedlin|kurczak|indyk|drob|schab|boczek|szynk|kie[lt]bas|pulled pork|parow|salami|mortadel|pasztet|"
           r"polendwic|poledwic|karkowk|lopatk|udk|udzik|skrzyd|filet|stek|gulasz|watrobk|zeberk|golonk|"
           r"kabanos|pierś|piers|rolada|klops|kotlet|mielone|wolow|wieprz|baleron|lardon|kaczk|kacz[ey]|ges\b|gesi|"
           r"karczek|frankfurt|parowk|serdelk|kiszk|cielec|cieleci|szynecz|poledwiczk|kindziuk|perliczk|"
           r"krolik|jagniec|cielec|podudz|cwiartk|kaszank|salceson|smalec|tuszk"),
    (BAKERY, r"chleb|bulk|bulecz|bagiet|rogal|rozek|croissant|focaccia|ciabatt|precel|drozdzowk|paczek|"
             r"chalk|bajgiel|tost|warkocz|cynamonk|sernik|briosz|panini|drozdzow|pieczyw|bagietk|struclk"),
    (FRUIT_VEG, r"imbir|pomidor|pitaj|kaki\b|awokad|jablk|banan|mandaryn|pomarancz|cytryn|limonk|grejpfrut|borowk|malin|truskawk|"
                r"kaki|ziemniak|marchew|cebul|czosn|papryk|ogor|salat|kapust|winogron|gruszk|awokado|kiwi|"
                r"brokul|kalafior|pieczark|szpinak|rzodkiew|buraki|seler|por\b|pietruszk|cukini|baklazan|"
                r"ananas|mango|granat|sliwk|brzoskw|nektaryn|arbuz|melon|figi|daktyl|owoc|warzyw|pomelo|marakuj|"
                r"kokos|kiwano|liczi|fenkul|rukol|roszponk|jarmuz|batat|wloszczyzn|brukselk|ziemniaczk|jablek|klementyn|"
                r"czeresn|wisni\b|gruszek"),
]
_NAME_RULES = [(cat, re.compile(r"(?:^|[^a-z])(?:" + rx + ")")) for cat, rx in _NAME_RULES]

# Kategorie sklepu (pierwszy poziom) → kategoria aplikacji
_TOP_RULES = [
    (DRINKS, r"bezalkohol"),
    (ALCOHOL, r"alkohol|piwo|piwa|wina|wino|zakatek"),
    (HOUSEHOLD, r"chemi|kosmety|higien|drogeri"),
    (PETS, r"zwierz"),
    (FRUIT_VEG, r"warzyw|owoc"),
    (MEAT, r"mies|wedlin|drob"),
    (DAIRY, r"nabial|ser|jaj|mlek"),
    (BAKERY, r"pieczyw|piekar|wypiek"),
    (FROZEN, r"mrozon|lody"),
    (READY, r"garmaz|gotow"),
    (DRINKS, r"napoj|wody|woda|soki|kawa|herbat|bezalkohol"),
    (SWEETS, r"slodycz|przekask"),
    (PANTRY, r"przetwor|sniadan|spozyw"),
]
_TOP_RULES = [(cat, re.compile(r"(?:^|[^a-z])(?:" + rx + ")")) for cat, rx in _TOP_RULES]
_NON_FOOD_TOP = re.compile(r"przemysl|kwiat|zabawk|odziez|dom\b|ogrod|elektron|papiernicz|dekorac|swiat|agd|sport")


def category_for(path, name=""):
    """Kategoria aplikacji z kategorii sklepu (od ogólnej) i nazwy; None – inne albo nie do porównywania.

    Zwraca krotkę (kategoria, spożywczy?), żeby można było pominąć towary przemysłowe. Alkohol ma własną
    kategorię (ALCOHOL) – aplikacja pokazuje go dopiero osobom, które potwierdzą, że mają 18 lat.
    """
    top = fold((path or [""])[0])
    text = fold(name)
    by_name = next((cat for cat, rx in _NAME_RULES if rx.search(text)), "?")
    for cat, rx in _TOP_RULES:
        if rx.search(top):
            if cat is None:
                return None, False
            # „Artykuły spożywcze” są ogólne – tam lepiej rozstrzyga nazwa
            if cat == PANTRY and by_name not in ("?", None):
                return by_name, True
            return cat, True
    if top and _NON_FOOD_TOP.search(top):
        return None, False
    return (by_name, True) if by_name != "?" else (None, not top)


def fill_categories(items):
    """Kategoria z nazwy dla ofert i promocji bez kategorii – też tych z cache, czytanych starszymi regułami
    (gazetka z OCR jest czytana raz). Zwraca liczbę uzupełnionych."""
    n = 0
    for item in items:
        if not item.get("category"):
            cat, _food = category_for(None, item.get("name") or "")
            if cat:
                item["category"] = cat
                n += 1
    return n


_AMOUNT = re.compile(r"(?:(\d+)\s*[x×]\s*)?(\d+(?:[.,]\d+)?)\s*(kg|g|ml|l)\b", re.I)


def packaging_from_name(name):
    """Gramatura z końca nazwy: „Mus jabłkowy Tymbark 200g” → „200 g”, „Deser 4x115g” → „4 x 115 g”."""
    found = list(_AMOUNT.finditer(name or ""))
    if not found:
        return None
    m = found[-1]
    count, value, unit = m.group(1), m.group(2), m.group(3).lower()
    return (f"{count} x " if count else "") + f"{value} {unit}"


# Szum OCR w nazwach („·Margaryna Kasia”, „Masło Ekstra zPolskiej. Mleczarni”)
_L = "a-ząćęłńóśźż"
_U = "A-ZĄĆĘŁŃÓŚŹŻ"
_LEAD = re.compile(r"^[\s•●·▪◦‣∙*|,.;:/_~\-–—]+")
_TRAIL = re.compile(r"[\s•●·▪◦‣∙*|,;:/_~\-–—]+$")
# urwana gramatura na końcu: „Dezodorant Nivea, 50-” (z „50-150 ml”) – sama liczba bez jednostki nic nie mówi
_CUT_AMOUNT = re.compile(r"[,\s]+\d+(?:[.,]\d+)?\s*[-–—]$")
# jednoliterowy przyimek/spójnik sklejony z następnym słowem: „zPolskiej” → „z Polskiej”, „iOchrona” → „i Ochrona”
# (tylko z, w, i, o, u, a – marki pisane „CamelCase” jak BoboVita czy YoPRO zostają bez zmian)
_GLUED = re.compile(rf"(?<![\w.'’])([zwioua])(?=[{_U}][{_L}]{{2}})")
# kropka sklejona ze słowem: „Polskiej.Mleczarni” → „Polskiej Mleczarni” (skróty „Dr.Oetker”, „V.s.o.p.” zostają)
_DOT_GLUED = re.compile(rf"(?<=[{_L}]{{4}})\.(?=[{_L}{_U}])")
# kropka po pełnym słowie w środku nazwy: „Jabłko. Hortex” → „Jabłko Hortex”. Polskie skróty kończą się spółgłoską
# („gaz.”, „energet.”, „but.”), pełne słowa często samogłoską lub „j”, a krótkie („jaj.”) zostawiamy
_DOT_WORD = re.compile(rf"(?<=[{_L}]{{4}}[aeiouyąęój])\.(?= [{_L}{_U}])")


def clean_name(name):
    """Wspólne porządki nazwy oferty: znaki i wypunktowania na brzegach, sklejone słowa, zbędne kropki, spacje."""
    text = re.sub(r"\s+", " ", name or "").strip()
    text = _LEAD.sub("", text)
    text = _CUT_AMOUNT.sub("", text)
    text = _TRAIL.sub("", text)
    text = _GLUED.sub(r"\1 ", text)
    text = _DOT_GLUED.sub(" ", text)
    text = _DOT_WORD.sub("", text)
    return re.sub(r"\s+", " ", text).strip()


def parse_amount(text):
    """„7,99 zł” → 7.99"""
    m = re.search(r"(\d+(?:[.,]\d{1,2})?)", text or "")
    return float(m.group(1).replace(",", ".")) if m else None


def promo(type_="NONE", qty=0, free=0, percent=0, loyalty=False, multiples=False):
    p = {"type": type_}
    if qty:
        p["qty"] = qty
    if free:
        p["free"] = free
    if percent:
        p["percent"] = percent
    if loyalty:
        p["loyalty"] = True
    if multiples:
        p["multiples"] = True
    return p


def offer(store_id, local_id, name, price, *, regular=None, promo_=None, packaging=None, image=None, url=None,
          category=None, per_kg=False, valid_from=None, valid_to=None, note=None, ean=None, non_loyalty=None):
    """Słownik zgodny z WebOffer (puste pola pomijamy – w aplikacji mają wartości domyślne).

    [non_loyalty] – cena bez karty / aplikacji sieci przy ofercie „z kartą” (nonLoyaltyPrice): aplikacja liczy ją
    użytkownikom, którzy nie mają tej karty."""
    o = {
        "id": f"web:{store_id}:{local_id}",
        "storeId": store_id,
        "name": clean_name(name),
        "price": round(float(price), 2),
    }
    optional = {
        "packaging": packaging,
        "imageUrl": image,
        "url": url,
        "category": category,
        "regularPrice": round(float(regular), 2) if regular else None,
        "nonLoyaltyPrice": round(float(non_loyalty), 2)
        if non_loyalty and promo_ and promo_.get("loyalty") and float(non_loyalty) > float(price) else None,
        "promo": promo_ if promo_ and promo_.get("type") != "NONE" else None,
        "perKg": True if per_kg else None,
        "validFrom": valid_from,
        "validTo": valid_to,
        "note": note,
        "ean": ean,
    }
    o.update({k: v for k, v in optional.items() if v is not None})
    return o


def is_ean(code):
    return bool(code) and code.isdigit() and len(code) in (8, 12, 13, 14)
