import json
import sys
from pathlib import Path


def load_request(path: str) -> dict:
    with Path(path).open("r", encoding="utf-8") as file:
        return json.load(file)


def score_with_flag_embedding(model_name: str, pairs: list[list[str]]) -> list[float]:
    from FlagEmbedding import FlagReranker

    reranker = FlagReranker(model_name, use_fp16=False)
    scores = reranker.compute_score(pairs)
    if isinstance(scores, float):
        return [scores]
    return [float(score) for score in scores]


def score_with_transformers(model_name: str, pairs: list[list[str]]) -> list[float]:
    import torch
    from transformers import AutoModelForSequenceClassification, AutoTokenizer

    tokenizer = AutoTokenizer.from_pretrained(model_name)
    model = AutoModelForSequenceClassification.from_pretrained(model_name)
    model.eval()

    with torch.no_grad():
        inputs = tokenizer(
            pairs,
            padding=True,
            truncation=True,
            return_tensors="pt",
            max_length=512,
        )
        scores = model(**inputs, return_dict=True).logits.view(-1).float()
    return [float(score) for score in scores.tolist()]


def main() -> int:
    if len(sys.argv) != 2:
        print("usage: bge_reranker.py <input-json>", file=sys.stderr)
        return 2

    request = load_request(sys.argv[1])
    query = request.get("query", "")
    model_name = request.get("model", "BAAI/bge-reranker-base")
    top_k = int(request.get("topK", 3))
    candidates = request.get("candidates", [])
    pairs = [[query, candidate.get("content") or ""] for candidate in candidates]

    if not pairs:
        print("[]")
        return 0

    try:
        scores = score_with_flag_embedding(model_name, pairs)
    except Exception as flag_error:
        try:
            scores = score_with_transformers(model_name, pairs)
        except Exception as transformers_error:
            print(
                "failed to load bge reranker with FlagEmbedding or transformers: "
                f"{flag_error}; {transformers_error}",
                file=sys.stderr,
            )
            return 1

    ranked = sorted(
        (
            {"id": candidate.get("id"), "score": score}
            for candidate, score in zip(candidates, scores)
        ),
        key=lambda item: item["score"],
        reverse=True,
    )
    print(json.dumps(ranked[:top_k], ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
