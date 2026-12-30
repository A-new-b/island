"""Small offline contract replay; no public network or real credentials."""
import os
import sqlite3
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import httpx

import main
from catalog import connect, make_item, read_pool, store_batch
from vectors import PublicIndex


class DiscoveryTest(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.path = str(Path(temp.name) / "island.db")
        self.enterContext(patch.dict(os.environ, ISLAND_DB=self.path, ISLAND_EMBEDDINGS_URL=""))
        self.enterContext(patch.multiple(main, TOKENS=["trial"], SOURCES=[], KEY=None))
        await self.enterAsyncContext(main.lifespan(main.app))
        self.client = await self.enterAsyncContext(httpx.AsyncClient(
            transport=httpx.ASGITransport(app=main.app), base_url="http://test",
            headers={"Authorization":"Bearer trial"}))
        self.db = main.app.state.db
        store_batch(self.db, "fixture", [
            make_item("https://a.example/p/1?utm_source=rss", "东京街拍：夜间取景实拍"),
            make_item("https://a.example/p/2", "摄影师的构图实践"),
            make_item("https://b.example/p/3", "一杯手冲咖啡"),
            make_item("https://a.example/p/1", "东京街拍：夜间取景实拍"),
        ], 50)

    async def test_contract(self):
        self.assertEqual((await self.client.get("/v1/usage", headers={"Authorization": ""})).status_code, 401)
        first = (await self.client.post("/v1/discover", json={"topics":["摄影"], "limit":2})).json()
        second = (await self.client.post("/v1/discover", json={"offset":first["next_offset"],
                                  "topics":["摄影"], "limit":2})).json()
        self.assertIsNone(second["next_offset"])
        self.assertEqual(len({x["id"] for x in first["items"] + second["items"]}), 3)
        self.assertEqual((await self.client.post("/v1/search", json={"q":"机器人"})).json()["items"], [])
        self.assertEqual(len((await self.client.post("/v1/search", json={"q":"街拍"})).json()["items"]), 2)
        seed = "https://a.example/p/1"
        related = (await self.client.post("/v1/similar", json={"id":seed})).json()
        self.assertEqual([x["id"] for x in related["items"]], ["https://a.example/p/2"])
        self.assertEqual(related["used"], 0)
        self.assertEqual((await self.client.post("/v1/similar", json={"q":"咖啡","web":True})).status_code, 422)

    def test_migration_and_retention(self):
        path = self.path + ".old"
        old = sqlite3.connect(path)
        old.execute("CREATE TABLE items (url,title,summary,published,source)")
        old.execute("INSERT INTO items VALUES ('https://a.example/p/0','旧文章','','','fixture')")
        old.commit()
        old.close()
        migrated = connect(path, ["fixture"], 50)
        self.addCleanup(migrated.close)
        store_batch(migrated, "fixture", read_pool(self.db), 50)
        self.assertEqual(len(read_pool(migrated)), 4)
        self.assertEqual(migrated.execute("SELECT COUNT(*) FROM items").fetchone()[0], 1)


class VectorsTest(unittest.IsolatedAsyncioTestCase):
    async def test_public_vectors(self):
        def reply(request):
            return httpx.Response(200, json={"data":[{"index":1,"embedding":[0,1]},
                                                    {"index":0,"embedding":[3,4]}]})
        index = PublicIndex("http://local.test/embeddings", "example")
        docs = [make_item("https://site.test/a","一"), make_item("https://site.test/b","二")]
        async with httpx.AsyncClient(transport=httpx.MockTransport(reply)) as client:
            await index.update(docs, client)
        self.assertAlmostEqual(index.similarities(docs[0]["id"])[docs[1]["id"]], .8)
