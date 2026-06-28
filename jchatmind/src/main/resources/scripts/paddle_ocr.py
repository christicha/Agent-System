import json
import sys
from contextlib import redirect_stdout
from pathlib import Path


def load_request(path: str) -> dict:
    with Path(path).open("r", encoding="utf-8-sig") as file:
        return json.load(file)


def extract_text(result) -> str:
    if not result:
        return ""

    if not isinstance(result, list):
        result = [result]

    new_api_lines = []
    for item in result:
        data = getattr(item, "json", None)
        if callable(data):
            data = data()
        if isinstance(data, dict):
            payload = data.get("res", data)
            texts = payload.get("rec_texts", [])
            new_api_lines.extend(
                text.strip()
                for text in texts
                if isinstance(text, str) and text.strip()
            )
    if new_api_lines:
        return "\n".join(new_api_lines)

    lines = []
    page_result = result[0] if isinstance(result, list) and len(result) == 1 else result
    if not isinstance(page_result, list):
        return ""

    for item in page_result:
        if (
            isinstance(item, (list, tuple))
            and len(item) >= 2
            and isinstance(item[1], (list, tuple))
            and item[1]
        ):
            text = item[1][0]
            if isinstance(text, str) and text.strip():
                lines.append(text.strip())
    return "\n".join(lines)


def main() -> int:
    if len(sys.argv) != 2:
        print("usage: paddle_ocr.py <input-json>", file=sys.stderr)
        return 2

    request = load_request(sys.argv[1])
    language = request.get("language", "ch")
    pages = request.get("pages") or []

    try:
        with redirect_stdout(sys.stderr):
            from paddleocr import PaddleOCR

            try:
                ocr = PaddleOCR(use_angle_cls=True, lang=language, show_log=False)
            except TypeError:
                ocr = PaddleOCR(lang=language)
    except Exception as error:
        print(f"failed to initialize PaddleOCR: {error}", file=sys.stderr)
        return 1

    output_pages = []
    for page in pages:
        page_number = int(page.get("page", 0))
        image_path = page.get("path", "")
        try:
            with redirect_stdout(sys.stderr):
                try:
                    result = ocr.ocr(image_path, cls=True)
                except TypeError:
                    result = ocr.predict(image_path)
            text = extract_text(result)
        except Exception as error:
            print(
                f"failed to OCR page {page_number}: {error}",
                file=sys.stderr,
            )
            text = ""
        output_pages.append({"page": page_number, "text": text})

    print(json.dumps({"pages": output_pages}, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
