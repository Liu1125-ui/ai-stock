# Phase-7 isolated forward archiving image (no product code, no secrets)
# Local base image ID pinned in runtime/general-five-day-forward-v1/audit/docker_image_lock.json
FROM aistock/algorithm:batch-dec18realize
WORKDIR /workspace/stock-system/experiments/general-five-day-forward-v1
RUN pip install --no-cache-dir \
    scipy==1.18.1 \
    scikit-learn==1.9.1 \
    joblib==1.6.0 \
    lightgbm==4.7.0
ENV PYTHONUNBUFFERED=1 \
    TZ=Asia/Shanghai \
    PYTHONDONTWRITEBYTECODE=1
COPY . /opt/forward-v1/code
ENTRYPOINT ["python", "entrypoint.py"]
CMD ["python", "daily_run.py"]