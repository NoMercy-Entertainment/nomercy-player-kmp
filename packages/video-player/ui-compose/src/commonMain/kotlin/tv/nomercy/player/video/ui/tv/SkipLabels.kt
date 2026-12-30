// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

internal fun TvChromeStrings.withSkipLabels(locale: String): TvChromeStrings {
	val labels = skipLabels[locale] ?: skipLabels[locale.substringBefore('-').lowercase()] ?: return this
	return copy(skipIntro = labels.first, skipOutro = labels.second)
}

private val bokmal = "Hopp over intro" to "Hopp over rulletekst"

private val skipLabels =
	mapOf(
		"af" to ("Slaan inleiding oor" to "Slaan krediete oor"),
		"ar" to ("تخطي المقدمة" to "تخطي شارة النهاية"),
		"bg" to ("Пропускане на интрото" to "Пропускане на надписите"),
		"bn" to ("ভূমিকা এড়িয়ে যান" to "শেষের নামতালিকা এড়িয়ে যান"),
		"ca" to ("Omet la introducció" to "Omet els crèdits"),
		"cs" to ("Přeskočit úvod" to "Přeskočit titulky"),
		"cy" to ("Hepgor y cyflwyniad" to "Hepgor y credydau"),
		"da" to ("Spring intro over" to "Spring rulletekster over"),
		"de" to ("Intro überspringen" to "Abspann überspringen"),
		"el" to ("Παράλειψη εισαγωγής" to "Παράλειψη τίτλων τέλους"),
		"es" to ("Omitir intro" to "Omitir créditos"),
		"et" to ("Jäta sissejuhatus vahele" to "Jäta lõputiitrid vahele"),
		"eu" to ("Saltatu sarrera" to "Saltatu kredituak"),
		"fa" to ("رد کردن مقدمه" to "رد کردن تیتراژ پایانی"),
		"fi" to ("Ohita alku" to "Ohita lopputekstit"),
		"fr" to ("Passer l’intro" to "Passer le générique"),
		"ga" to ("Scipeáil an réamhrá" to "Scipeáil na creidiúintí"),
		"gl" to ("Saltar a introdución" to "Saltar os créditos"),
		"gu" to ("પ્રસ્તાવના છોડો" to "અંતિમ શ્રેય છોડો"),
		"he" to ("דילוג על הפתיח" to "דילוג על כתוביות הסיום"),
		"hi" to ("परिचय छोड़ें" to "अंतिम क्रेडिट छोड़ें"),
		"hr" to ("Preskoči uvod" to "Preskoči odjavnu špicu"),
		"hu" to ("Bevezető átugrása" to "Stáblista átugrása"),
		"hy" to ("Բաց թողնել ներածությունը" to "Բաց թողնել վերջնագրերը"),
		"id" to ("Lewati intro" to "Lewati kredit akhir"),
		"is" to ("Sleppa inngangi" to "Sleppa lokatexta"),
		"it" to ("Salta intro" to "Salta titoli di coda"),
		"ja" to ("オープニングをスキップ" to "エンディングをスキップ"),
		"ka" to ("შესავლის გამოტოვება" to "ტიტრების გამოტოვება"),
		"kk" to ("Кіріспені өткізу" to "Титрлерді өткізу"),
		"km" to ("រំលងការណែនាំ" to "រំលងបញ្ជីឈ្មោះចុងរឿង"),
		"kn" to ("ಪರಿಚಯ ಬಿಟ್ಟುಬಿಡಿ" to "ಕೊನೆಯ ಶೀರ್ಷಿಕೆಗಳನ್ನು ಬಿಟ್ಟುಬಿಡಿ"),
		"ko" to ("오프닝 건너뛰기" to "엔딩 건너뛰기"),
		"ku" to ("Destpêkê derbas bike" to "Dawiyê derbas bike"),
		"ky" to ("Киришүүнү өткөрүү" to "Титрлерди өткөрүү"),
		"lo" to ("ຂ້າມບົດນຳ" to "ຂ້າມລາຍຊື່ທ້າຍເລື່ອງ"),
		"lt" to ("Praleisti įžangą" to "Praleisti titrus"),
		"lv" to ("Izlaist ievadu" to "Izlaist beigu titrus"),
		"mk" to ("Прескокни го воведот" to "Прескокни ја одјавната шпица"),
		"ml" to ("ആമുഖം ഒഴിവാക്കുക" to "അവസാന ക്രെഡിറ്റുകൾ ഒഴിവാക്കുക"),
		"mn" to ("Эхлэлийг алгасах" to "Төгсгөлийн бичгийг алгасах"),
		"mr" to ("प्रस्तावना वगळा" to "शेवटची श्रेयनामावली वगळा"),
		"ms" to ("Langkau intro" to "Langkau kredit akhir"),
		"my" to ("အဖွင့်ကို ကျော်ရန်" to "အပိတ်စာတန်းကို ကျော်ရန်"),
		"nb" to bokmal,
		"ne" to ("परिचय छोड्नुहोस्" to "अन्तिम श्रेय छोड्नुहोस्"),
		"nl" to ("Intro overslaan" to "Aftiteling overslaan"),
		"nn" to ("Hopp over introen" to "Hopp over rulleteksten"),
		"no" to bokmal,
		"oc" to ("Sautar l’introduccion" to "Sautar lo generic"),
		"pa" to ("ਜਾਣ-ਪਛਾਣ ਛੱਡੋ" to "ਅੰਤ ਦੇ ਕ੍ਰੈਡਿਟ ਛੱਡੋ"),
		"pl" to ("Pomiń czołówkę" to "Pomiń napisy końcowe"),
		"pt" to ("Saltar introdução" to "Saltar créditos"),
		"pt-BR" to ("Pular abertura" to "Pular créditos"),
		"ro" to ("Sari peste introducere" to "Sari peste generic"),
		"ru" to ("Пропустить заставку" to "Пропустить титры"),
		"si" to ("හැඳින්වීම මඟ හරින්න" to "අවසන් නාමාවලිය මඟ හරින්න"),
		"sk" to ("Preskočiť úvod" to "Preskočiť titulky"),
		"sl" to ("Preskoči uvod" to "Preskoči odjavno špico"),
		"sq" to ("Kalo hyrjen" to "Kalo titrat e fundit"),
		"sr" to ("Прескочи увод" to "Прескочи одјавну шпицу"),
		"sv" to ("Hoppa över intro" to "Hoppa över eftertexter"),
		"sw" to ("Ruka utangulizi" to "Ruka majina ya mwisho"),
		"ta" to ("அறிமுகத்தைத் தவிர்" to "இறுதிப் பெயர்களைத் தவிர்"),
		"te" to ("పరిచయాన్ని దాటవేయి" to "ముగింపు క్రెడిట్లను దాటవేయి"),
		"tg" to ("Гузаронидани муқаддима" to "Гузаронидани навиштаҷоти охир"),
		"th" to ("ข้ามบทนำ" to "ข้ามเครดิตท้ายเรื่อง"),
		"tl" to ("Laktawan ang panimula" to "Laktawan ang mga kredito"),
		"tr" to ("Girişi atla" to "Jeneriği atla"),
		"uk" to ("Пропустити заставку" to "Пропустити титри"),
		"ur" to ("تعارف چھوڑیں" to "اختتامی نام چھوڑیں"),
		"uz" to ("Kirishni o‘tkazish" to "Yakuniy titrlarni o‘tkazish"),
		"vi" to ("Bỏ qua mở đầu" to "Bỏ qua danh đề"),
		"xh" to ("Tsiba intshayelelo" to "Tsiba amagama okuphela"),
		"yo" to ("Fò ìṣáájú" to "Fò orúkọ àwọn olùkópa"),
		"zh" to ("跳过片头" to "跳过片尾"),
		"zh-TW" to ("略過片頭" to "略過片尾"),
		"zu" to ("Yeqa isingeniso" to "Yeqa amagama okuphela"),
	)
