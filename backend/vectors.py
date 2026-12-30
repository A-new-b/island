"""Optional, CPU-friendly adapter for a self-hosted /v1/embeddings service."""
import logging
import math

import httpx

from catalog import read_pool


class PublicIndex:
    def __init__(self, endpoint, model):
        self.endpoint, self.model = endpoint, model
        self.vectors = {}

    async def refresh(self, db, client):
        try:
            await self.update(read_pool(db), client)
        except (httpx.HTTPError, TypeError, ValueError, KeyError, ArithmeticError):
            logging.warning("Embedding service unavailable; using lexical similarity")

    async def update(self, items, client):
        current = {x["id"]: x["title"] + " " + x["reason"] for x in items}
        self.vectors = {k: v for k, v in self.vectors.items() if current.get(k) == v[0]}
        new = [k for k in current if k not in self.vectors]
        for start in range(0, len(new), 16):
            ids = new[start:start+16]
            response = await client.post(self.endpoint, json={
                "model": self.model, "input": [current[k] for k in ids]})
            response.raise_for_status()
            rows = sorted(response.json()["data"], key=lambda x: x["index"])
            if [r["index"] for r in rows] != list(range(len(ids))):
                raise ValueError("incomplete vectors")
            for key, row in zip(ids, rows):
                values = row["embedding"]
                length = math.hypot(*values)
                if length and math.isfinite(length):
                    self.vectors[key] = (current[key], [v / length for v in values])

    def similarities(self, item_id):
        if item_id not in self.vectors:
            return {}
        seed = self.vectors[item_id][1]
        return {key: sum(a * b for a, b in zip(seed, v))
                for key, (_, v) in self.vectors.items() if len(seed) == len(v)}
