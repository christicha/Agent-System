import json
import sys
from pathlib import Path


def load_request(path: str) -> dict:
    with Path(path).open("r", encoding="utf-8-sig") as file:
        return json.load(file)


def encode_with_sentence_transformers(model_name: str, texts: list[str]) -> list[list[float]]:
    from sentence_transformers import SentenceTransformer

    model = SentenceTransformer(model_name)
    embeddings = model.encode(
        texts,
        normalize_embeddings=True,
        convert_to_numpy=True,
        show_progress_bar=False,
    )
    if len(embeddings.shape) == 1:
        embeddings = embeddings.reshape(1, -1)
    return [[float(value) for value in row.tolist()] for row in embeddings]


def encode_with_transformers(model_name: str, texts: list[str]) -> list[list[float]]:
    import torch
    import torch.nn.functional as F
    from transformers import AutoModel, AutoTokenizer

    tokenizer = AutoTokenizer.from_pretrained(model_name)
    model = AutoModel.from_pretrained(model_name)
    model.eval()

    with torch.no_grad():
        inputs = tokenizer(
            texts,
            padding=True,
            truncation=True,
            max_length=512,
            return_tensors="pt",
        )
        outputs = model(**inputs)
        token_embeddings = outputs.last_hidden_state
        attention_mask = inputs["attention_mask"].unsqueeze(-1).expand(token_embeddings.size()).float()
        pooled = torch.sum(token_embeddings * attention_mask, dim=1) / torch.clamp(
            attention_mask.sum(dim=1),
            min=1e-9,
        )
        pooled = F.normalize(pooled, p=2, dim=1)
    return [[float(value) for value in row] for row in pooled.tolist()]


def main() -> int:
    if len(sys.argv) != 2:
        print("usage: local_embedding.py <input-json>", file=sys.stderr)
        return 2

    request = load_request(sys.argv[1])
    model_name = request.get("model", "BAAI/bge-large-zh-v1.5")
    texts = request.get("texts") or []
    texts = [text if isinstance(text, str) and text.strip() else " " for text in texts]

    if not texts:
        print(json.dumps({"embedding": [], "embeddings": []}, ensure_ascii=False))
        return 0

    try:
        embeddings = encode_with_sentence_transformers(model_name, texts)
    except Exception as sentence_transformers_error:
        try:
            embeddings = encode_with_transformers(model_name, texts)
        except Exception as transformers_error:
            print(
                "failed to load local embedding model with sentence-transformers or transformers: "
                f"{sentence_transformers_error}; {transformers_error}",
                file=sys.stderr,
            )
            return 1

    print(
        json.dumps(
            {
                "embedding": embeddings[0],
                "embeddings": embeddings,
            },
            ensure_ascii=False,
        )
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
