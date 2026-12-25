"""Starts the pretend server inside the smoothness test (:perf), on the phone itself."""
import argparse


def run(media):
    import server
    server.ARGS = argparse.Namespace(port=8770, host="127.0.0.1", media=media)
    server.Server(("127.0.0.1", 8770), server.H).serve_forever()
