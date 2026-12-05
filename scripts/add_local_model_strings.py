#!/usr/bin/env python3
"""Insert nm_local_model_* strings into every nm_strings.xml (English + 16 locales).

House rules enforced here, matching NmStringsParityTest: every locale gets
exactly the English keys, placeholders match (%1$d in nm_local_model_downloading),
no exclamation marks, no em dashes, no bare double quotes, French apostrophes
escaped as \\'.
"""
import sys
from pathlib import Path

RES = Path.home() / "workspace/added-repos/nanoMuse/android/src/android/app/src/main/res"

STRINGS = {
    "values": {
        "nm_local_model_title": "On-device models",
        "nm_local_model_intro": "Free models that run on this phone, with no key and no network. Download one, then pick it as the chat model.",
        "nm_local_model_download": "Download",
        "nm_local_model_downloading": "Downloading, %1$d%%",
        "nm_local_model_paused": "Paused",
        "nm_local_model_downloaded": "Downloaded",
        "nm_local_model_delete": "Delete",
        "nm_local_model_failed": "Download failed",
        "nm_local_model_needs_token": "Needs a Hugging Face token",
        "nm_local_model_not_downloaded": "Not downloaded",
        "nm_local_model_token_title": "Hugging Face token",
        "nm_local_model_token_sub": "Only Gemma models need one. Accept the Gemma license on Hugging Face, then paste a read token here.",
        "nm_local_model_token_hint": "Paste a Hugging Face read token",
        "nm_local_model_in_memory": "In memory",
        "nm_local_model_unload": "Unload",
    },
    "values-de": {
        "nm_local_model_title": "Modelle auf dem Gerät",
        "nm_local_model_intro": "Kostenlose Modelle, die auf diesem Telefon laufen, ohne Schlüssel und ohne Netzwerk. Lade eines herunter und wähle es dann als Chat-Modell.",
        "nm_local_model_download": "Herunterladen",
        "nm_local_model_downloading": "Wird heruntergeladen, %1$d%%",
        "nm_local_model_paused": "Pausiert",
        "nm_local_model_downloaded": "Heruntergeladen",
        "nm_local_model_delete": "Löschen",
        "nm_local_model_failed": "Herunterladen fehlgeschlagen",
        "nm_local_model_needs_token": "Braucht ein Hugging-Face-Token",
        "nm_local_model_not_downloaded": "Nicht heruntergeladen",
        "nm_local_model_token_title": "Hugging-Face-Token",
        "nm_local_model_token_sub": "Nur Gemma-Modelle brauchen eines. Akzeptiere die Gemma-Lizenz auf Hugging Face und füge hier ein Lese-Token ein.",
        "nm_local_model_token_hint": "Hugging-Face-Lese-Token einfügen",
        "nm_local_model_in_memory": "Im Speicher",
        "nm_local_model_unload": "Entladen",
    },
    "values-es": {
        "nm_local_model_title": "Modelos en el dispositivo",
        "nm_local_model_intro": "Modelos gratuitos que se ejecutan en este teléfono, sin clave y sin red. Descarga uno y elígelo como modelo de chat.",
        "nm_local_model_download": "Descargar",
        "nm_local_model_downloading": "Descargando, %1$d%%",
        "nm_local_model_paused": "En pausa",
        "nm_local_model_downloaded": "Descargado",
        "nm_local_model_delete": "Eliminar",
        "nm_local_model_failed": "La descarga falló",
        "nm_local_model_needs_token": "Necesita un token de Hugging Face",
        "nm_local_model_not_downloaded": "Sin descargar",
        "nm_local_model_token_title": "Token de Hugging Face",
        "nm_local_model_token_sub": "Solo los modelos Gemma lo necesitan. Acepta la licencia de Gemma en Hugging Face y pega aquí un token de lectura.",
        "nm_local_model_token_hint": "Pega un token de lectura de Hugging Face",
        "nm_local_model_in_memory": "En memoria",
        "nm_local_model_unload": "Liberar",
    },
    "values-fil": {
        "nm_local_model_title": "Mga model sa device",
        "nm_local_model_intro": "Libreng mga model na tumatakbo sa teleponong ito, walang key at walang network. Mag-download ng isa, pagkatapos ay piliin ito bilang chat model.",
        "nm_local_model_download": "I-download",
        "nm_local_model_downloading": "Nagda-download, %1$d%%",
        "nm_local_model_paused": "Naka-pause",
        "nm_local_model_downloaded": "Na-download",
        "nm_local_model_delete": "Tanggalin",
        "nm_local_model_failed": "Hindi nagtagumpay ang pag-download",
        "nm_local_model_needs_token": "Kailangan ng Hugging Face token",
        "nm_local_model_not_downloaded": "Hindi pa na-download",
        "nm_local_model_token_title": "Hugging Face token",
        "nm_local_model_token_sub": "Mga modelong Gemma lang ang nangangailangan nito. Tanggapin ang lisensya ng Gemma sa Hugging Face, pagkatapos ay mag-paste ng read token dito.",
        "nm_local_model_token_hint": "Mag-paste ng Hugging Face read token",
        "nm_local_model_in_memory": "Nasa memory",
        "nm_local_model_unload": "Alisin sa memory",
    },
    "values-fr": {
        "nm_local_model_title": "Modèles sur l\\'appareil",
        "nm_local_model_intro": "Des modèles gratuits qui tournent sur ce téléphone, sans clé et sans réseau. Téléchargez-en un, puis choisissez-le comme modèle de discussion.",
        "nm_local_model_download": "Télécharger",
        "nm_local_model_downloading": "Téléchargement, %1$d%%",
        "nm_local_model_paused": "En pause",
        "nm_local_model_downloaded": "Téléchargé",
        "nm_local_model_delete": "Supprimer",
        "nm_local_model_failed": "Le téléchargement a échoué",
        "nm_local_model_needs_token": "Nécessite un jeton Hugging Face",
        "nm_local_model_not_downloaded": "Non téléchargé",
        "nm_local_model_token_title": "Jeton Hugging Face",
        "nm_local_model_token_sub": "Seuls les modèles Gemma en ont besoin. Acceptez la licence Gemma sur Hugging Face, puis collez un jeton de lecture ici.",
        "nm_local_model_token_hint": "Coller un jeton de lecture Hugging Face",
        "nm_local_model_in_memory": "En mémoire",
        "nm_local_model_unload": "Décharger",
    },
    "values-in": {
        "nm_local_model_title": "Model di perangkat",
        "nm_local_model_intro": "Model gratis yang berjalan di ponsel ini, tanpa kunci dan tanpa jaringan. Unduh satu, lalu pilih sebagai model chat.",
        "nm_local_model_download": "Unduh",
        "nm_local_model_downloading": "Mengunduh, %1$d%%",
        "nm_local_model_paused": "Dijeda",
        "nm_local_model_downloaded": "Diunduh",
        "nm_local_model_delete": "Hapus",
        "nm_local_model_failed": "Unduhan gagal",
        "nm_local_model_needs_token": "Perlu token Hugging Face",
        "nm_local_model_not_downloaded": "Belum diunduh",
        "nm_local_model_token_title": "Token Hugging Face",
        "nm_local_model_token_sub": "Hanya model Gemma yang membutuhkannya. Terima lisensi Gemma di Hugging Face, lalu tempel token baca di sini.",
        "nm_local_model_token_hint": "Tempel token baca Hugging Face",
        "nm_local_model_in_memory": "Di memori",
        "nm_local_model_unload": "Bongkar",
    },
    "values-ja": {
        "nm_local_model_title": "デバイス上のモデル",
        "nm_local_model_intro": "キーもネットワークも不要で、この電話で動く無料モデル。1つダウンロードして、チャットモデルとして選んでください。",
        "nm_local_model_download": "ダウンロード",
        "nm_local_model_downloading": "ダウンロード中、%1$d%%",
        "nm_local_model_paused": "一時停止中",
        "nm_local_model_downloaded": "ダウンロード済み",
        "nm_local_model_delete": "削除",
        "nm_local_model_failed": "ダウンロードに失敗しました",
        "nm_local_model_needs_token": "Hugging Faceトークンが必要です",
        "nm_local_model_not_downloaded": "未ダウンロード",
        "nm_local_model_token_title": "Hugging Faceトークン",
        "nm_local_model_token_sub": "Gemmaモデルのみ必要です。Hugging FaceでGemmaライセンスに同意し、読み取りトークンをここに貼り付けてください。",
        "nm_local_model_token_hint": "Hugging Face読み取りトークンを貼り付け",
        "nm_local_model_in_memory": "メモリ内",
        "nm_local_model_unload": "アンロード",
    },
    "values-ko": {
        "nm_local_model_title": "기기 내 모델",
        "nm_local_model_intro": "키나 네트워크 없이 이 전화기에서 실행되는 무료 모델입니다. 하나를 다운로드한 뒤 채팅 모델로 선택하세요.",
        "nm_local_model_download": "다운로드",
        "nm_local_model_downloading": "다운로드 중, %1$d%%",
        "nm_local_model_paused": "일시 정지됨",
        "nm_local_model_downloaded": "다운로드됨",
        "nm_local_model_delete": "삭제",
        "nm_local_model_failed": "다운로드 실패",
        "nm_local_model_needs_token": "Hugging Face 토큰 필요",
        "nm_local_model_not_downloaded": "다운로드되지 않음",
        "nm_local_model_token_title": "Hugging Face 토큰",
        "nm_local_model_token_sub": "Gemma 모델에만 필요합니다. Hugging Face에서 Gemma 라이선스에 동의한 뒤 읽기 토큰을 여기에 붙여넣으세요.",
        "nm_local_model_token_hint": "Hugging Face 읽기 토큰 붙여넣기",
        "nm_local_model_in_memory": "메모리에 있음",
        "nm_local_model_unload": "메모리에서 내리기",
    },
    "values-ms": {
        "nm_local_model_title": "Model pada peranti",
        "nm_local_model_intro": "Model percuma yang berjalan pada telefon ini, tanpa kunci dan tanpa rangkaian. Muat turun satu, kemudian pilihnya sebagai model sembang.",
        "nm_local_model_download": "Muat turun",
        "nm_local_model_downloading": "Memuat turun, %1$d%%",
        "nm_local_model_paused": "Dijeda",
        "nm_local_model_downloaded": "Dimuat turun",
        "nm_local_model_delete": "Padam",
        "nm_local_model_failed": "Muat turun gagal",
        "nm_local_model_needs_token": "Memerlukan token Hugging Face",
        "nm_local_model_not_downloaded": "Belum dimuat turun",
        "nm_local_model_token_title": "Token Hugging Face",
        "nm_local_model_token_sub": "Hanya model Gemma memerlukannya. Terima lesen Gemma di Hugging Face, kemudian tampal token baca di sini.",
        "nm_local_model_token_hint": "Tampal token baca Hugging Face",
        "nm_local_model_in_memory": "Dalam memori",
        "nm_local_model_unload": "Nyahmuat",
    },
    "values-pl": {
        "nm_local_model_title": "Modele na urządzeniu",
        "nm_local_model_intro": "Darmowe modele działające na tym telefonie, bez klucza i bez sieci. Pobierz jeden, a potem wybierz go jako model czatu.",
        "nm_local_model_download": "Pobierz",
        "nm_local_model_downloading": "Pobieranie, %1$d%%",
        "nm_local_model_paused": "Wstrzymano",
        "nm_local_model_downloaded": "Pobrano",
        "nm_local_model_delete": "Usuń",
        "nm_local_model_failed": "Pobieranie nie powiodło się",
        "nm_local_model_needs_token": "Wymaga tokenu Hugging Face",
        "nm_local_model_not_downloaded": "Nie pobrano",
        "nm_local_model_token_title": "Token Hugging Face",
        "nm_local_model_token_sub": "Potrzebują go tylko modele Gemma. Zaakceptuj licencję Gemma na Hugging Face, a potem wklej tutaj token odczytu.",
        "nm_local_model_token_hint": "Wklej token odczytu Hugging Face",
        "nm_local_model_in_memory": "W pamięci",
        "nm_local_model_unload": "Usuń z pamięci",
    },
    "values-pt-rBR": {
        "nm_local_model_title": "Modelos no dispositivo",
        "nm_local_model_intro": "Modelos gratuitos que rodam neste telefone, sem chave e sem rede. Baixe um e escolha-o como modelo de chat.",
        "nm_local_model_download": "Baixar",
        "nm_local_model_downloading": "Baixando, %1$d%%",
        "nm_local_model_paused": "Pausado",
        "nm_local_model_downloaded": "Baixado",
        "nm_local_model_delete": "Excluir",
        "nm_local_model_failed": "O download falhou",
        "nm_local_model_needs_token": "Precisa de um token do Hugging Face",
        "nm_local_model_not_downloaded": "Não baixado",
        "nm_local_model_token_title": "Token do Hugging Face",
        "nm_local_model_token_sub": "Só os modelos Gemma precisam de um. Aceite a licença Gemma no Hugging Face e cole um token de leitura aqui.",
        "nm_local_model_token_hint": "Cole um token de leitura do Hugging Face",
        "nm_local_model_in_memory": "Na memória",
        "nm_local_model_unload": "Descarregar",
    },
    "values-ro": {
        "nm_local_model_title": "Modele pe dispozitiv",
        "nm_local_model_intro": "Modele gratuite care rulează pe acest telefon, fără cheie și fără rețea. Descarcă unul, apoi alege-l ca model de chat.",
        "nm_local_model_download": "Descarcă",
        "nm_local_model_downloading": "Se descarcă, %1$d%%",
        "nm_local_model_paused": "Întrerupt",
        "nm_local_model_downloaded": "Descărcat",
        "nm_local_model_delete": "Șterge",
        "nm_local_model_failed": "Descărcarea a eșuat",
        "nm_local_model_needs_token": "Necesită un token Hugging Face",
        "nm_local_model_not_downloaded": "Nedescărcat",
        "nm_local_model_token_title": "Token Hugging Face",
        "nm_local_model_token_sub": "Doar modelele Gemma au nevoie de unul. Acceptă licența Gemma pe Hugging Face, apoi lipește aici un token de citire.",
        "nm_local_model_token_hint": "Lipește un token de citire Hugging Face",
        "nm_local_model_in_memory": "În memorie",
        "nm_local_model_unload": "Eliberează",
    },
    "values-ru": {
        "nm_local_model_title": "Модели на устройстве",
        "nm_local_model_intro": "Бесплатные модели, которые работают на этом телефоне без ключа и без сети. Скачайте одну и выберите её как модель чата.",
        "nm_local_model_download": "Скачать",
        "nm_local_model_downloading": "Скачивание, %1$d%%",
        "nm_local_model_paused": "Приостановлено",
        "nm_local_model_downloaded": "Скачано",
        "nm_local_model_delete": "Удалить",
        "nm_local_model_failed": "Скачивание не удалось",
        "nm_local_model_needs_token": "Нужен токен Hugging Face",
        "nm_local_model_not_downloaded": "Не скачано",
        "nm_local_model_token_title": "Токен Hugging Face",
        "nm_local_model_token_sub": "Он нужен только моделям Gemma. Примите лицензию Gemma на Hugging Face, затем вставьте сюда токен чтения.",
        "nm_local_model_token_hint": "Вставьте токен чтения Hugging Face",
        "nm_local_model_in_memory": "В памяти",
        "nm_local_model_unload": "Выгрузить",
    },
    "values-th": {
        "nm_local_model_title": "โมเดลบนอุปกรณ์",
        "nm_local_model_intro": "โมเดลฟรีที่ทำงานบนโทรศัพท์เครื่องนี้ ไม่ต้องใช้คีย์และไม่ต้องใช้เครือข่าย ดาวน์โหลดหนึ่งโมเดล แล้วเลือกเป็นโมเดลแชท",
        "nm_local_model_download": "ดาวน์โหลด",
        "nm_local_model_downloading": "กำลังดาวน์โหลด %1$d%%",
        "nm_local_model_paused": "หยุดชั่วคราว",
        "nm_local_model_downloaded": "ดาวน์โหลดแล้ว",
        "nm_local_model_delete": "ลบ",
        "nm_local_model_failed": "ดาวน์โหลดไม่สำเร็จ",
        "nm_local_model_needs_token": "ต้องใช้โทเค็น Hugging Face",
        "nm_local_model_not_downloaded": "ยังไม่ได้ดาวน์โหลด",
        "nm_local_model_token_title": "โทเค็น Hugging Face",
        "nm_local_model_token_sub": "เฉพาะโมเดล Gemma เท่านั้นที่ต้องใช้ ยอมรับใบอนุญาต Gemma บน Hugging Face แล้ววางโทเค็นอ่านที่นี่",
        "nm_local_model_token_hint": "วางโทเค็นอ่านของ Hugging Face",
        "nm_local_model_in_memory": "ในหน่วยความจำ",
        "nm_local_model_unload": "นำออกจากหน่วยความจำ",
    },
    "values-tr": {
        "nm_local_model_title": "Cihazdaki modeller",
        "nm_local_model_intro": "Anahtar ve ağ gerektirmeden bu telefonda çalışan ücretsiz modeller. Birini indirin, sonra sohbet modeli olarak seçin.",
        "nm_local_model_download": "İndir",
        "nm_local_model_downloading": "İndiriliyor, %1$d%%",
        "nm_local_model_paused": "Duraklatıldı",
        "nm_local_model_downloaded": "İndirildi",
        "nm_local_model_delete": "Sil",
        "nm_local_model_failed": "İndirme başarısız oldu",
        "nm_local_model_needs_token": "Hugging Face belirteci gerekiyor",
        "nm_local_model_not_downloaded": "İndirilmedi",
        "nm_local_model_token_title": "Hugging Face belirteci",
        "nm_local_model_token_sub": "Yalnızca Gemma modelleri ister. Hugging Face üzerinde Gemma lisansını kabul edin, sonra buraya bir okuma belirteci yapıştırın.",
        "nm_local_model_token_hint": "Hugging Face okuma belirteci yapıştırın",
        "nm_local_model_in_memory": "Bellekte",
        "nm_local_model_unload": "Bellekten kaldır",
    },
    "values-zh": {
        "nm_local_model_title": "设备上的模型",
        "nm_local_model_intro": "无需密钥、无需联网即可在这部手机上运行的免费模型。下载一个，然后将其选为聊天模型。",
        "nm_local_model_download": "下载",
        "nm_local_model_downloading": "下载中，%1$d%%",
        "nm_local_model_paused": "已暂停",
        "nm_local_model_downloaded": "已下载",
        "nm_local_model_delete": "删除",
        "nm_local_model_failed": "下载失败",
        "nm_local_model_needs_token": "需要 Hugging Face 令牌",
        "nm_local_model_not_downloaded": "未下载",
        "nm_local_model_token_title": "Hugging Face 令牌",
        "nm_local_model_token_sub": "只有 Gemma 模型需要。先在 Hugging Face 上接受 Gemma 许可，再把读取令牌粘贴到这里。",
        "nm_local_model_token_hint": "粘贴 Hugging Face 读取令牌",
        "nm_local_model_in_memory": "已载入内存",
        "nm_local_model_unload": "从内存卸载",
    },
    "values-zh-rTW": {
        "nm_local_model_title": "裝置上的模型",
        "nm_local_model_intro": "無需金鑰、無需連網即可在這部手機上執行的免費模型。下載一個，然後將其選為聊天模型。",
        "nm_local_model_download": "下載",
        "nm_local_model_downloading": "下載中，%1$d%%",
        "nm_local_model_paused": "已暫停",
        "nm_local_model_downloaded": "已下載",
        "nm_local_model_delete": "刪除",
        "nm_local_model_failed": "下載失敗",
        "nm_local_model_needs_token": "需要 Hugging Face 權杖",
        "nm_local_model_not_downloaded": "未下載",
        "nm_local_model_token_title": "Hugging Face 權杖",
        "nm_local_model_token_sub": "只有 Gemma 模型需要。先在 Hugging Face 上接受 Gemma 授權，再把讀取權杖貼到這裡。",
        "nm_local_model_token_hint": "貼上 Hugging Face 讀取權杖",
        "nm_local_model_in_memory": "已載入記憶體",
        "nm_local_model_unload": "從記憶體卸載",
    },
}

ORDER = list(STRINGS["values"].keys())

def main():
    errors = []
    for locale, table in STRINGS.items():
        if list(table.keys()) != ORDER:
            errors.append(f"{locale}: key order differs from English")
            continue
        path = RES / locale / "nm_strings.xml"
        text = path.read_text(encoding="utf-8")
        if "nm_local_model_title" in text:
            errors.append(f"{locale}: strings already present, skipping")
            continue
        block = "\n    <!-- On-device models (io.github.nanomuse.models.LocalModels) -->\n"
        for key in ORDER:
            block += f'    <string name="{key}">{table[key]}</string>\n'
        if "</resources>" not in text:
            errors.append(f"{locale}: no </resources> found")
            continue
        text = text.replace("</resources>", block + "</resources>", 1)
        path.write_text(text, encoding="utf-8")
        print(f"{locale}: added {len(ORDER)} strings")
    # House-rule checks on the new strings, mirroring NmStringsParityTest.
    for locale, table in STRINGS.items():
        for key, value in table.items():
            if "!" in value or "！" in value:
                errors.append(f"{locale}/{key}: exclamation mark")
            if "—" in value:
                errors.append(f"{locale}/{key}: em dash")
            if '"' in value:
                errors.append(f"{locale}/{key}: bare double quote")
            if key == "nm_local_model_downloading" and "%1$d" not in value:
                errors.append(f"{locale}/{key}: placeholder missing")
    if errors:
        print("ERRORS:")
        for e in errors:
            print(" -", e)
        sys.exit(1)
    print("OK: all 17 files updated, house checks pass")

if __name__ == "__main__":
    main()
