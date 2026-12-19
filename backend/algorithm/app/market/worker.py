"""Short lived market collection worker; parent owns the deadline."""
import json
import os
import re
import sys
from .providers import BaostockProvider
from .collector import run

def main():
    try:
        command=json.loads(sys.stdin.read(4096))
        name=command.get('provider')
        if name=='baostock-expanded':
            from .mainland_daily import MainlandDaily
            provider=MainlandDaily()
        elif name=='baostock':
            provider=BaostockProvider()
        elif name=='akshare' and os.environ.get('AKSHARE_COLLECTION_ENABLED','false').lower()=='true':
            from .akshare_source import AkshareProvider
            provider=AkshareProvider()
        elif name=='akshare-sina' and os.environ.get('AKSHARE_COLLECTION_ENABLED','false').lower()=='true':
            from .expanded_daily_source import ExpandedDailyProvider
            provider=ExpandedDailyProvider()
        elif name == 'akshare-forecast-pilot' and os.environ.get('AKSHARE_FORECAST_PILOT_ENABLED', 'false').lower() == 'true':
            from datetime import date, timedelta
            from app.forecast.akshare_pilot import AkshareForecastSource
            if not isinstance(command.get('operationId'), str) or not re.fullmatch(r'[A-Za-z0-9_-]{1,128}', command['operationId']):
                raise ValueError('invalid forecast pilot operation')
            through = (date.fromisoformat(command['end']) + timedelta(days=30)).isoformat()
            result = dict(operationId=command['operationId'],
                          **AkshareForecastSource().collect(command['instrumentId'], command['start'], command['end'], through))
            sys.stdout.write('AISTOCK_CANDIDATE:' + json.dumps(result, separators=(',', ':')) + '\n')
            return
        else:
            raise ValueError('unsupported provider')
        result=run(command.get('operationId'),provider,command.get('instrumentId'),command.get('start'),command.get('end'))
    except Exception:
        result=dict(operationId=None,state='SOURCE_INVALID',candidate=None,errorCode='SOURCE_INVALID',retryAt=None)
    sys.stdout.write('AISTOCK_CANDIDATE:'+json.dumps(result,separators=(',',':'),ensure_ascii=False)+'\n')

if __name__=='__main__': main()
