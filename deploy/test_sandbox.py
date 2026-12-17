from datetime import datetime, timedelta, timezone
import io
import unittest
from contextlib import redirect_stdout

from sandbox import verify_plan


class FreePlanGuardTest(unittest.TestCase):
    def setUp(self):
        self.now = datetime.now(timezone.utc)
        self.plan = dict(accountPlanType="FREE", accountPlanStatus="ACTIVE",
                         accountPlanExpirationDate=self.now + timedelta(days=2),
                         accountPlanRemainingCredits={"amount": 3, "unit": "USD"})

    def test_valid(self):
        with redirect_stdout(io.StringIO()):
            verify_plan(self.plan, self.now)

    def test_refusal(self):
        for change in (dict(accountPlanType="PAID"), dict(accountPlanStatus="EXPIRED"),
                       dict(accountPlanExpirationDate=None),
                       dict(accountPlanExpirationDate=self.now + timedelta(minutes=30)),
                       dict(accountPlanRemainingCredits=None),
                       dict(accountPlanRemainingCredits={"amount": 0.5, "unit": "USD"}),
                       dict(accountPlanRemainingCredits={"amount": 10, "unit": "EUR"})):
            with self.subTest(change=change), redirect_stdout(io.StringIO()), self.assertRaises(SystemExit):
                verify_plan({**self.plan, **change}, self.now)
