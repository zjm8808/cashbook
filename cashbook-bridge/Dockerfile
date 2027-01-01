FROM python:3.11-alpine
WORKDIR /app
COPY app.py /app/app.py
ENV PYTHONUNBUFFERED=1
ENV PORT=8092
EXPOSE 8092
CMD ["python3", "/app/app.py"]
