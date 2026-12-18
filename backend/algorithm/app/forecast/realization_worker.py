"""Collect paired market evidence through an existing forecast cutoff."""
import json
import sys

from app.forecast.provider import ForecastSource

result = ForecastSource().collect(json.load(sys.stdin), realization=True)
print("AISTOCK_FORECAST:" + json.dumps(result, separators=(",", ":")))
