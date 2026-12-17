import json
import unittest
from unittest.mock import Mock
from src.handler import store


class SummaryTests(unittest.TestCase):
    def setUp(self):
        self.s3 = Mock()
        self.data = {"lotId": 1, "capacity": 10, "occupied": 6, "reserved": 1}

    def send(self, data):
        return store({"body": json.dumps(data)}, self.s3, "demo")["statusCode"]

    def test_aggregate(self):
        self.assertEqual(201, self.send(self.data))
        call = self.s3.put_object.call_args.kwargs
        self.assertEqual(3, json.loads(call["Body"])["available"])
        self.assertTrue(call["Key"].startswith("summaries/"))

    def test_no_personal_fields(self):
        self.assertEqual(400, self.send(dict(self.data, driverId="blocked")))
        self.s3.put_object.assert_not_called()

    def test_invalid_readings(self):
        for value in [-1, 11, True, "1", None]:
            self.assertEqual(400, self.send(dict(self.data, occupied=value)))
        self.s3.put_object.assert_not_called()
